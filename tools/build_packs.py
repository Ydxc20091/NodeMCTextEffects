"""Build the complete pack and the pre-overlay variants."""
import argparse
import hashlib
import json
import os
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "tools/rp-engine/src/main"
CORE = "assets/minecraft/shaders/"
VERSION = "NodeMC Text Effects"
RANGES = (
    (18, 22, 13, 0), (32, 32, 32, 0), (34, 34, 34, 0), (42, 46, 42, 0),
    (55, 55, 55, 0), (63, 64, 63, 0), (69, 75, 69, 0),
    (84, 84, 84, 0), (88, 88, 88, 0), (97, 97, 97, 1),
)
LEGACY = {
    "7": (7, "1.17–1.17.1"), "8-0": (8, "1.18"), "8-1": (8, "1.18.1"),
    "8": (8, "1.18.2"), "9": (9, "1.19–1.19.2"), "12": (12, "1.19.3"),
    "13": (13, "1.19.4"), "15": (15, "1.20–1.20.1"),
}
LABELS = {"modern": "1.20.2–26.3", **{key: value[1] for key, value in LEGACY.items()}}


def command(name):
    build_java = os.environ.get("TEXTFX_BUILD_JAVA_HOME")
    if build_java:
        return str(Path(build_java) / "bin" / name)
    return name


def json_bytes(data):
    return (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode()


def build_shaders(work, gson):
    compiler = SOURCE / "java/ai/resourcepack/engine/core/textfx"
    classes = work / "classes"
    modules = ("TextEffectGlsl", "TextEffectPresets", "TextEffectShaders")
    if not gson.is_file():
        raise FileNotFoundError(f"Build dependency not found: {gson}")
    classes.mkdir()
    subprocess.run([command("javac"), "-encoding", "UTF-8", "-cp", str(gson), "-d", str(classes),
                    *(str(compiler / (module + ".java")) for module in modules),
                    str(ROOT / "tools/CompileTextEffects.java")], check=True)
    classpath = os.pathsep.join(map(str, (classes, gson, SOURCE / "resources")))
    effects = ",".join((ROOT / "tools/effect-ids.txt").read_text("utf-8").split())
    out = work / "compiled"
    subprocess.run([command("java"), "-cp", classpath, "CompileTextEffects", str(out), effects], check=True)
    return out


def write_resourcepack(where, files, metadata):
    with ZipFile(where, "w") as archive:
        entries = {"pack.mcmeta": json_bytes(metadata), **files}
        for name, data in sorted(entries.items()):
            item = ZipInfo(name)
            item.compress_type = ZIP_DEFLATED
            archive.writestr(item, data)


def shaders(compiled, group):
    base = compiled / str(group)
    return {file.relative_to(base).as_posix(): file.read_bytes() for file in base.rglob("*") if file.is_file()}


def early_fog(files, cylindrical):
    """Keep the renderer used before 1.18.2 split the two fog shapes."""
    key = "core/rendertype_text.vsh"
    shader = files[key].decode("utf-8")
    before = "vertexDistance = fog_distance(ModelViewMat, IViewRotMat * Position, FogShape);"
    if shader.count(before) != 1:
        raise ValueError("1.17 fog override does not match source")
    if cylindrical:
        after = """vec3 fogPosition = IViewRotMat * Position;
    float horizontal = length((ModelViewMat * vec4(fogPosition.x, 0.0, fogPosition.z, 1.0)).xyz);
    float vertical = length((ModelViewMat * vec4(0.0, fogPosition.y, 0.0, 1.0)).xyz);
    vertexDistance = max(horizontal, vertical);"""
    else:
        after = "vertexDistance = length((ModelViewMat * vec4(Position, 1.0)).xyz);"
        shader = shader.replace("uniform mat3 IViewRotMat;\n", "")
    shader = shader.replace(before, after).replace("uniform int FogShape;\n", "")
    program = json.loads(files["core/rendertype_text.json"])
    unused = ("FogShape",) if cylindrical else ("FogShape", "IViewRotMat")
    program["uniforms"] = [u for u in program["uniforms"] if u["name"] not in unused]
    return {**files, key: shader.encode(), "core/rendertype_text.json": json_bytes(program)}


def with_intensity(files):
    """Preserve Minecraft's luminance texture path alongside its RGBA text path."""
    variants = dict(files)
    core = "core/rendertype_text"
    if core + ".vsh" not in files:
        return variants  # 26.2+ uses the same program with IS_GRAYSCALE.
    for extension in (".vsh", ".fsh"):
        shader = files[core + extension].decode("utf-8")
        first, rest = shader.split("\n", 1)
        if extension == ".fsh":
            vanilla = "vec4 color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;"
            if shader.count(vanilla) != 1:
                raise ValueError("Intensity shader requires the exact vanilla color assignment")
            rest = rest.replace(vanilla, vanilla.replace("texCoord0) *", "texCoord0).rrrr *"))
        variants[core + "_intensity" + extension] = (first + "\n#define IS_GRAYSCALE\n" + rest).encode()
    if core + ".json" in files:
        program = json.loads(files[core + ".json"])
        for key in ("vertex", "fragment"):
            program[key] += "_intensity"
        variants[core + "_intensity.json"] = json_bytes(program)
    return variants


def write_packs(compiled, target, embed):
    target.mkdir(parents=True, exist_ok=True)
    embed.mkdir(parents=True, exist_ok=True)
    packs = {}
    paths = {}
    modern = {}
    overlays = []
    for low, high, group, minor in RANGES:
        layer = f"nodemc_textfx_{low}"
        overlays.append({"directory": layer, "formats": [low, high],
                         "min_format": [low, 0], "max_format": [high, minor]})
        for path, body in with_intensity(shaders(compiled, group)).items():
            modern[f"{layer}/{CORE}{path}"] = body
    paths["modern"] = target / "NodeMCTextEffects-resourcepack.zip"
    meta = {"pack": {"description": VERSION, "pack_format": 18, "supported_formats": [18, 97],
                     "min_format": [18, 0], "max_format": [97, 1]}, "overlays": {"entries": overlays}}
    write_resourcepack(paths["modern"], modern, meta)

    legacy_dir = target / "legacy-packs"
    legacy_dir.mkdir(exist_ok=True)
    old = shaders(compiled, 13)
    for key, (fmt, _) in LEGACY.items():
        dest = legacy_dir / f"NodeMCTextEffects-format-{key}.zip"
        files = early_fog(old, key == "8-1") if key in ("7", "8-0", "8-1") else old
        write_resourcepack(dest, {CORE + name: body for name, body in with_intensity(files).items()},
                           {"pack": {"pack_format": fmt, "description": VERSION}})
        paths[key] = dest
    for name, path in paths.items():
        raw = path.read_bytes()
        packs[name] = {"file": path.name, "versions": LABELS[name], "sha1": hashlib.sha1(raw).hexdigest(),
                       "sha256": hashlib.sha256(raw).hexdigest()}
    (embed / "effects.json").write_bytes((compiled / "effects.json").read_bytes())
    (embed / "packs.json").write_bytes(json_bytes(packs))
    (target / "packs.json").write_bytes(json_bytes(packs))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gson", type=Path, required=True)
    parser.add_argument("--target", type=Path, default=ROOT / "target")
    parser.add_argument("--generated", type=Path, default=ROOT / "target/generated-resources")
    args = parser.parse_args()
    with TemporaryDirectory(prefix="nodemc-textfx-") as directory:
        write_packs(build_shaders(Path(directory), args.gson.resolve()), args.target, args.generated)


if __name__ == "__main__":
    main()
