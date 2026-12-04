"""Check the final ZIPs against the corresponding official client shader libraries."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
from zipfile import ZipFile

import moderngl
import numpy as np

from download_clients import CLIENT_CACHE, DEFAULTS
from pack_formats import overlay_covers

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "target"
CORE = "assets/minecraft/shaders/"


def expand(source, client, flags):
    includes = set()

    def include(match):
        namespace, filename = match[1].split(":", 1) if ":" in match[1] else ("minecraft", match[1])
        path = f"assets/{namespace}/shaders/include/{filename}"
        if path in includes:
            return ""
        includes.add(path)
        source = client.read(path).decode("utf-8-sig")
        return pattern.sub(include, re.sub(r"^\s*#version[^\n]*", "", source, flags=re.M))

    pattern = re.compile(r"^\s*#(?:moj_import|include)\s*<([^>]+)>", re.M)
    expanded = pattern.sub(include, source)
    header, rest = expanded.split("\n", 1)
    # Test #define branches the vanilla rendering pipelines pass to both stages.
    return header + "\n" + "".join(f"#define {flag}\n" for flag in flags) + rest


def pair(client, pack, version, flags, core):
    metadata = json.loads(pack.read("pack.mcmeta"))
    roots = [""] + [row["directory"] + "/" for row in metadata.get("overlays", {}).get("entries", [])
                    if overlay_covers(row, version)]
    programs = []
    for extension in ("vsh", "fsh"):
        path = f"{CORE}core/{core}.{extension}"
        chosen = next((root + path for root in reversed(roots) if root + path in pack.namelist()), None)
        if chosen is None:
            raise ValueError(f"Resource pack does not select {path} for {version}")
        programs.append(expand(pack.read(chosen).decode("utf-8"), client, flags))
    return programs


class Raster:
    def __init__(self, gl, source, format_id):
        self.gl = gl
        self.program = gl.program(vertex_shader=source[0], fragment_shader=source[1])
        self.owned = [self.program]
        self.format_id = format_id

    def keep(self, resource):
        self.owned.append(resource)
        return resource

    def configure(self, fixture):
        program, gl = self.program, self.gl
        self.width, self.height = fixture["size"]
        self.frame = self.keep(gl.framebuffer([self.keep(gl.texture(fixture["size"], 4))]))
        identity = np.eye(4, dtype="f4")
        matrix = fixture["projection"].T.astype("f4").tobytes()
        self.uniform("ProjMat", matrix, write=True)
        self.uniform("ModelViewMat", identity.tobytes(), write=True)
        self.uniform("IViewRotMat", np.eye(3, dtype="f4").tobytes(), write=True)
        self.uniform("FogStart", 1e5)
        self.uniform("FogEnd", 2e5)
        self.uniform("FogColor", (0.0, 0.0, 0.0, 0.0))
        self.uniform("ColorModulator", (1.0, 1.0, 1.0, 1.0))
        self.uniform("FogShape", 0)
        if self.format_id < 75:
            globals_data = struct.pack("4fi", self.width, self.height, 1, 0, 0)
            time_offset = 12
        elif self.format_id >= 97:
            globals_data = struct.pack("3if3ff2f2i", 10, 64, 10, 1, -0.5, -0.5, -0.5, 0,
                                       self.width, self.height, 0, 0)
            time_offset = 28
        else:
            globals_data = struct.pack("3i4x3f4x2f2f2i", 10, 64, 10, -0.5, -0.5, -0.5,
                                       self.width, self.height, 1, 0, 0, 0)
            time_offset = 44
        transforms = identity.tobytes() + struct.pack("4f", 1, 1, 1, 1) + bytes(16) + identity.tobytes()
        if self.format_id >= 97:
            transforms = identity.tobytes() * 2 + struct.pack("4f", 1, 1, 1, 1) + bytes(16)
        blocks = {
            "Projection": matrix,
            "Fog": struct.pack("10f", 0.2, 0.6, 0.9, 1, *([1e5] * 6)),
            "DynamicTransforms": transforms,
            "Globals": globals_data,
        }
        self.clock = None
        for index, (name, raw) in enumerate(blocks.items()):
            if name in program:
                block = program[name]
                block.binding = index
                buffer = self.keep(gl.buffer(raw.ljust(block.size, b"\0")))
                buffer.bind_to_uniform_block(index)
                if name == "Globals":
                    self.clock = buffer
                    # The fixture's time follows the exact vanilla Globals layout.
                    self.time_offset = time_offset

        pixels = fixture["atlas"]
        atlas = self.keep(gl.texture((pixels.shape[1], pixels.shape[0]), 4, pixels.tobytes()))
        atlas.filter = (moderngl.NEAREST, moderngl.NEAREST)
        atlas.repeat_x = atlas.repeat_y = False
        atlas.use(0)
        self.keep(gl.texture((16, 16), 4, bytes([255] * 1024))).use(2)
        self.uniform("Sampler0", 0)
        self.uniform("Sampler2", 2)
        self.color_buffer = self.keep(gl.buffer(reserve=4 * 4 * 4))
        vertices = fixture["vertices"]
        attributes = [
            (self.keep(gl.buffer(vertices[:, :3].tobytes())), "3f", "Position"),
            (self.keep(gl.buffer(vertices[:, 3:].tobytes())), "2f", "UV0"),
            (self.color_buffer, "4f", "Color"),
            (self.keep(gl.buffer(np.zeros((4, 2), dtype="i4").tobytes())), "2i", "UV2"),
        ]
        indices = self.keep(gl.buffer(np.array([0, 1, 2, 0, 2, 3], dtype="i4").tobytes()))
        self.vao = self.keep(gl.vertex_array(program, [a for a in attributes if a[2] in program], indices))

    def uniform(self, key, value, write=False):
        if key in self.program:
            if write:
                self.program[key].write(value)
            else:
                self.program[key].value = value

    def read(self, color, seconds):
        value = np.asarray(color, dtype="f4") / 255
        self.color_buffer.write(np.tile(value, (4, 1)).tobytes())
        game_time = seconds / 1200
        self.uniform("GameTime", game_time)
        if self.clock is not None:
            self.clock.write(struct.pack("f", game_time), offset=self.time_offset)
        self.frame.use()
        self.gl.viewport = (0, 0, self.width, self.height)
        self.frame.clear()
        self.vao.render(mode=moderngl.TRIANGLES)
        return np.frombuffer(self.frame.read(components=4), dtype="u1").reshape((self.height, self.width, 4)).copy()

    def close(self):
        for resource in reversed(self.owned):
            resource.release()


def glyph_fixture():
    atlas = np.zeros((32, 32, 4), dtype=np.uint8)
    atlas[9:15, 9:15, :3] = 255
    atlas[9:15, 9, 3] = atlas[9:15, 14, 3] = atlas[11, 9:15, 3] = 255
    uv0, uv1 = 8.01 / 32, 15.99 / 32
    vertices = np.array([[144, 74, 0, uv0, uv0], [144, 106, 0, uv0, uv1],
                         [176, 106, 0, uv1, uv1], [176, 74, 0, uv1, uv0]], dtype="f4")
    projection = np.array([[2 / 320, 0, 0, -1], [0, -2 / 180, 0, 1],
                           [0, 0, -0.01, 0], [0, 0, 0, 1]], dtype="f4")
    return {"size": (320, 180), "atlas": atlas, "vertices": vertices, "projection": projection}


def unicode_fixture():
    fixture = glyph_fixture()
    atlas = np.zeros((64, 64, 4), dtype=np.uint8)
    atlas[17:31, 17:31, :3] = 255
    atlas[17:31, 17:19, 3] = atlas[17:31, 29:31, 3] = atlas[21:23, 17:31, 3] = 255
    fixture["atlas"] = atlas
    return fixture


def draw_checks(gl, client, archive, format_id, core, effects, grayscale=False):
    flags = ()
    if core == "text":
        flags = ("IS_GUI", "IS_GRAYSCALE") if grayscale else ("IS_GUI",)
    variant = core + "_intensity" if grayscale and core != "text" else core
    programs = pair(client, archive, format_id, flags, variant)
    colors = [tuple(bytes.fromhex(effect["color"][1:])) + (255,) for effect in effects]
    stable = (225, 211, 183, 255)
    ordinary = [expand(client.read(f"{CORE}core/{variant}.{ext}").decode("utf-8"), client, flags)
                for ext in ("vsh", "fsh")]
    for fixture in (glyph_fixture(), unicode_fixture()):
        if grayscale:
            atlas = fixture["atlas"]
            atlas[:, :, :3] = atlas[:, :, 3:4]
            atlas[:, :, 3] = 255
        baseline = Raster(gl, ordinary, format_id[0])
        changed = Raster(gl, programs, format_id[0])
        try:
            baseline.configure(fixture)
            changed.configure(fixture)
            expected = baseline.read(stable, 0.35)
            actual = changed.read(stable, 0.35)
            assert np.count_nonzero(expected[:, :, 3]) > 15
            assert np.array_equal(expected, actual), "normal text changed"
            test_times = (0.04, 0.21, 0.43, 0.78, 1.07, 1.8, 3.1)
            for row, color in zip(effects, colors):
                frames = [changed.read(color, t) for t in test_times]
                assert any(np.count_nonzero(frame[:, :, 3]) > 12 for frame in frames), row["key"]
                if row["key"] == "tremor":
                    assert any(not np.array_equal(frames[0], frame) for frame in frames[1:]), "static tremor"
                    assert any(np.count_nonzero((frame[:, :, 0] > 140) & (frame[:, :, 1] < 90)) > 15
                               for frame in frames), "wrong tremor color"
                    legacy = (183, color[1], 163, 255)
                    assert np.array_equal(changed.read(legacy, 0.43), frames[2]), "book encoding changed"
        finally:
            changed.close()
            baseline.close()
    if core == "text" and not grayscale:
        defines = [(), ("IS_SEE_THROUGH",), ("IS_GUI", "IS_GRAYSCALE")]
        if format_id[0] >= 97:
            oit = ("OIT", "OIT_WAVELET_RANK 2", "OIT_COEFF_COUNT 8", "OIT_COEFF_ATTACHMENT_COUNT 2")
            defines += [oit + ("OIT_ALPHA_ONLY", "OIT_DEPTH_BOUNDS"),
                        oit + ("OIT_ALPHA_ONLY", "OIT_TRANSMITTANCE"), oit + ("OIT_ACCUMULATE",)]
        for branch in defines:
            stages = pair(client, archive, format_id, branch, core)
            shader = gl.program(vertex_shader=stages[0], fragment_shader=stages[1])
            shader.release()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=CLIENT_CACHE)
    parser.add_argument("versions", nargs="*", default=DEFAULTS)
    args = parser.parse_args()
    gl = moderngl.create_standalone_context()
    gl.disable(moderngl.BLEND | moderngl.DEPTH_TEST | moderngl.CULL_FACE)
    rows = []
    effects = json.loads((BUILD / "generated-resources/effects.json").read_text("utf-8"))
    for version in args.versions:
        with ZipFile(args.cache / version / "client.jar") as client:
            formats = json.loads(client.read("version.json"))["pack_version"]
            pack_id = formats.get("resource", formats.get("resource_major"))
            minor = formats.get("resource_minor", 0)
            legacy_key = {"1.18": "8-0", "1.18.1": "8-1"}.get(version, str(pack_id))
            pack = (BUILD / "legacy-packs" / f"NodeMCTextEffects-format-{legacy_key}.zip") if pack_id < 18 else (
                    BUILD / "NodeMCTextEffects-resourcepack.zip")
            core = "text" if pack_id >= 88 else "rendertype_text"
            try:
                with ZipFile(pack) as resource:
                    draw_checks(gl, client, resource, (pack_id, minor), core, effects)
                    draw_checks(gl, client, resource, (pack_id, minor), core, effects, grayscale=True)
            except Exception as error:
                raise RuntimeError(f"{version} pack {pack_id}.{minor}") from error
            rows.append({"client": version, "resource_format": [pack_id, minor], "effects": len(effects),
                         "ascii_and_unicode": True, "ordinary_pixels_identical": True,
                         "pack_sha256": hashlib.sha256(pack.read_bytes()).hexdigest()})
            print(f"{version} {pack_id}.{minor} / {len(effects)} effects OK", flush=True)
    report = {"renderer": gl.info["GL_RENDERER"], "verification": "OpenGL offscreen draw, official client includes", "checks": rows}
    (BUILD / "shader-verification.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
