"""Boot the shipped JAR against registered runtimes with temporary configuration profiles."""
import argparse
import hashlib
import http.server
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import threading
import time
from tempfile import TemporaryDirectory
import uuid
from zipfile import BadZipFile, ZipFile

import yaml

from pack_formats import overlay_covers

ROOT = Path(__file__).resolve().parents[1]
TEXTFX = ROOT / "target/NodeMCTextEffects-1.0.0.jar"
PACK = ROOT / "target/NodeMCTextEffects-resourcepack.zip"
DEFAULTS = ("paper-1.21.11", "paper-26.1.2", "folia-26.2", "paper-26.3")


def read_log(path):
    return path.read_text(encoding="utf-8", errors="replace")


def wait_for(process, path, check, seconds):
    limit = time.monotonic() + seconds
    while time.monotonic() < limit:
        logs = read_log(path)
        if check(logs):
            return logs
        if process.poll() is not None:
            break
        time.sleep(0.25)
    raise RuntimeError(read_log(path)[-5500:])


def free_port():
    with socket.socket() as bind:
        bind.bind(("127.0.0.1", 0))
        return bind.getsockname()[1]


class Assets(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/fixture.zip":
            self.send_error(404)
            return
        data = PACK.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", "application/zip")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, message, *args):
        pass


def prepare(directory, port, pack_port, dependencies):
    plugins = directory / "plugins"
    plugins.mkdir()
    shutil.copy2(TEXTFX, plugins / TEXTFX.name)
    config = yaml.safe_load((ROOT / "src/main/resources/config.yml").read_text("utf-8"))
    config["chat"]["enabled"] = True
    config["resource-pack"]["mode"] = "hosted"
    config["resource-pack"]["bundles"]["modern"]["url"] = f"http://127.0.0.1:{pack_port}/fixture.zip"
    config["integrations"]["craft-engine"] = bool(dependencies)
    (plugins / "NodeMCTextEffects").mkdir()
    (plugins / "NodeMCTextEffects/config.yml").write_text(yaml.safe_dump(config, allow_unicode=True), encoding="utf-8")
    props = {"server-ip":"127.0.0.1", "server-port":port, "white-list":"false", "enforce-secure-profile":"false",
             "online-mode":"false", "allow-nether":"false", "level-type":"minecraft:flat", "generate-structures":"false",
             "level-name":"text-fixture", "simulation-distance":3, "view-distance":3, "max-players":4, "spawn-protection":0}
    props["generator-settings"] = json.dumps({"biome": "minecraft:plains", "layers": [
        {"block": "minecraft:bedrock", "height": 1}, {"block": "minecraft:grass_block", "height": 1}
    ]})
    (directory / "server.properties").write_text("".join(f"{a}={b}\n" for a,b in props.items()), encoding="utf-8")
    (directory / "bukkit.yml").write_text("settings:\n  allow-end: false\n", encoding="utf-8")
    (directory / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    offline = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:FxTester").digest(), version=3)
    (directory / "ops.json").write_text(json.dumps([{"uuid":str(offline),"name":"FxTester","level":4,"bypassesPlayerLimit":False}]))
    if dependencies:
        for jar in dependencies:
            shutil.copy2(jar, plugins / jar.name)
        pack = plugins / "CraftEngine/resources/textfx_verify"
        (pack / "configuration").mkdir(parents=True)
        with ZipFile(dependencies[0]) as archive:
            ce_config = archive.read("config.yml").decode("utf-8")
        # Keep CraftEngine's configuration-phase pack separate from the pack receipt test.
        if "    send-on-join: true" not in ce_config:
            raise RuntimeError("CraftEngine delivery settings moved")
        (plugins / "CraftEngine/config.yml").write_text(
            ce_config.replace("    send-on-join: true", "    send-on-join: false", 1), encoding="utf-8"
        )
        (pack / "pack.yml").write_text("namespace: textfx_verify\n", encoding="utf-8")
        (pack / "configuration/items.yml").write_text(
            'items:\n  textfx_verify:paper:\n    material: paper\n    data:\n      item-name: "<fx:tremor>CE_MARK</fx>"\n',
            encoding="utf-8")
        with ZipFile(PACK) as resource:
            resource.extractall(pack / "resourcepack")


def merged_pack_matches(directory):
    expected_prefix = "nodemc_textfx_84/assets/minecraft/shaders/core/"
    names = ["rendertype_text" + ext for ext in (".vsh", ".fsh")]
    path = directory / "plugins/CraftEngine/generated/resource_pack.zip"
    try:
        with ZipFile(PACK) as source, ZipFile(path) as merged:
            roots = [""]
            for entry in json.loads(merged.read("pack.mcmeta")).get("overlays", {}).get("entries", []):
                if overlay_covers(entry, (84, 0)):
                    roots.append(entry["directory"] + "/")
            visible = set(merged.namelist())
            for name in names:
                rel = "assets/minecraft/shaders/core/" + name
                match = next((root + rel for root in reversed(roots) if root + rel in visible), None)
                if match is None or merged.read(match) != source.read(expected_prefix + name):
                    return False
            return True
    except (FileNotFoundError, BadZipFile):
        return False


def smoke(name, row, pack_port, profiles, dependencies):
    entry = Path(row["default"]["entry_path"]).resolve(strict=True)
    java = os.environ.get(f"TEXTFX_RUNTIME_JAVA{row['default']['java_major']}", "java")
    jar = entry / "server.jar"
    if not jar.is_file():
        jar = entry / "paper.jar"
    assert jar.is_file() and (entry / "versions" / row["mc"]).is_dir()
    path = (profiles / name).resolve(strict=True)
    assert path.is_relative_to(profiles)

    with TemporaryDirectory(prefix=".textfx-smoke-", dir=path) as scratch:
        directory = Path(scratch).resolve()
        assert directory.parent == path and directory.name.startswith(".textfx-smoke-")
        version = row["mc"]
        integrations = bool(dependencies)
        gameplay = name in ("paper-1.21.11", "paper-26.1.2")
        port = free_port()
        prepare(directory, port, pack_port, dependencies)
        log = directory / "console.log"
        argv = [java,"-Xms512M","-Xmx2G","-Dfile.encoding=UTF-8",f"-DbundlerRepoDir={entry}",
                "-jar",str(jar),"nogui"]
        success = None
        with log.open("wb") as output:
            process = subprocess.Popen(argv, cwd=directory, stdout=output, stderr=subprocess.STDOUT,
                                       stdin=subprocess.PIPE, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            def console(line):
                process.stdin.write((line + "\n").encode("utf-8"))
                process.stdin.flush()
            try:
                wait_for(process, log, lambda lines: "Done (" in lines, 155 if integrations else 80)
                console("textfx export tremor CheckPack")
                data = wait_for(process, log, lambda lines: "CheckPack" in lines and "#fc0cf8" in lines.lower(), 18)
                assert "已加载 32 种文字特效" in data, data[-2000:]
                assert "Error occurred while enabling NodeMCTextEffects" not in data
                success = {"runtime": name, "console": True, "registers": 32,
                           "CE_provider_registered": "CraftEngine 已注册 <fx:效果名> 标签" in data if integrations else None}
                if integrations:
                    assert success["CE_provider_registered"], data[-4500:]
                    wait_for(process, log, lambda lines: "nodemctextfx" in lines, 18)
                    console("ce reload pack")
                    wait_for(process, log, lambda lines: merged_pack_matches(directory), 45)
                    success["CE_resource_pack_contains_shader"] = True
                if gameplay:
                    client_ver = "26.1.2" if version == "26.1.2" else version
                    probe = subprocess.run(["node", str(ROOT / "verification/client.cjs"), str(port), client_ver,
                                            "integrations" if integrations else "plain"],
                                           check=True, timeout=80, capture_output=True, encoding="utf-8")
                    success["protocol_clients"] = json.loads(probe.stdout.splitlines()[-1])
                print(f"{name} OK", flush=True)
            except subprocess.CalledProcessError as error:
                print(error.stderr[-5200:], flush=True)
                raise
            finally:
                if process.poll() is None:
                    try:
                        console("stop")
                        process.wait(timeout=32)
                    except (OSError, subprocess.TimeoutExpired):
                        process.kill()
                        process.wait(timeout=6)
                retained = ROOT / "target"
                shutil.copyfile(log, retained / f"{name}-smoke.log")
        return success


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--registry", type=Path, required=True, help="registered server runtimes in registry.json")
    parser.add_argument("--ce", type=Path, help="CraftEngine 26.10 JAR for the Paper 26.1.2 check")
    parser.add_argument("--papi", type=Path, help="PlaceholderAPI 2.12.3 JAR for the Paper 26.1.2 check")
    parser.add_argument("targets", nargs="*", default=DEFAULTS)
    args = parser.parse_args()
    versions = {e["environment"]: e for e in json.loads(args.registry.read_text("utf-8-sig"))["environments"]
                if e.get("default") and e["default"].get("entry_path")}
    profiles = (args.registry.resolve().parent / "config-profiles").resolve(strict=True)
    if "paper-26.1.2" in args.targets and (not args.ce or not args.papi):
        parser.error("Paper 26.1.2 integration check requires --ce and --papi")
    results = []
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Assets) as assets:
        thread = threading.Thread(target=assets.serve_forever, daemon=True)
        thread.start()
        try:
            for name in args.targets:
                dependencies = (args.ce, args.papi) if name == "paper-26.1.2" else ()
                results.append(smoke(name, versions[name], assets.server_port, profiles, dependencies))
        finally:
            assets.shutdown()
    report = {"plugin_sha256": hashlib.sha256(TEXTFX.read_bytes()).hexdigest(), "results": results}
    (ROOT / "target/server-verification.json").write_text(json.dumps(report, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")


if __name__ == "__main__":
    main()
