"""Cache official client JARs used to check the shipped shaders."""
import argparse
import hashlib
import json
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.request import urlopen

MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
CLIENT_CACHE = Path(__file__).resolve().parents[1] / "target/client-cache"
DEFAULTS = ("1.17", "1.17.1", "1.18", "1.18.1", "1.18.2", "1.19", "1.19.1", "1.19.2", "1.19.3", "1.19.4",
            "1.20", "1.20.1", "1.20.2", "1.20.3", "1.20.4", "1.20.5", "1.20.6",
            "1.21", "1.21.1", "1.21.2", "1.21.3", "1.21.4", "1.21.5", "1.21.6", "1.21.7", "1.21.8",
            "1.21.9", "1.21.10", "1.21.11", "26.1", "26.1.1", "26.1.2", "26.2", "26.3")


def read_json(url):
    with urlopen(url, timeout=30) as response:
        return json.load(response)


def verified(path, expected):
    if not path.is_file() or path.stat().st_size != expected["size"]:
        return False
    with path.open("rb") as file:
        digest = hashlib.sha1()
        for block in iter(lambda: file.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest() == expected["sha1"]


def fetch(row, root):
    version = row["id"]
    info = read_json(row["url"])
    client = info["downloads"]["client"]
    folder = root / version
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / "client.jar"
    if not verified(path, client):
        with NamedTemporaryFile(dir=folder, suffix=".download", delete=False) as file:
            tmp = Path(file.name)
        try:
            with urlopen(client["url"], timeout=50) as response, tmp.open("wb") as file:
                for block in iter(lambda: response.read(1 << 20), b""):
                    file.write(block)
            if not verified(tmp, client):
                raise ValueError(f"{version}: client checksum mismatch")
            os.replace(tmp, path)
        finally:
            tmp.unlink(missing_ok=True)
    print(f"{version} {client['sha1']}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=CLIENT_CACHE)
    parser.add_argument("versions", nargs="*", default=DEFAULTS)
    args = parser.parse_args()
    versions = {row["id"]: row for row in read_json(MANIFEST)["versions"]}
    with ThreadPoolExecutor(5) as pool:
        list(pool.map(lambda version: fetch(versions[version], args.cache), args.versions))


if __name__ == "__main__":
    main()
