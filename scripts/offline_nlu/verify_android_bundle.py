#!/usr/bin/env python3
"""Verify the frozen, device-tested V7.2 bundle in the source tree or built APK."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "platforms/android/app/src/main/assets/motonlu"
CHECKPOINT = "37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73"
EXPECTED = {
    "model.onnx": "0f0b39d99a751ffeebaa9a96891ea051fdf5cf5b660549c519e3bd55115e7435",
    "vocab.json": "84f8bfb7313d20587fa80fe7309d482aa9efda4d03bebfe95bedce6066fa732f",
    "fixtures.json": "fe5c87834c3d43e5cb6dee715ba357637e8fa645894dd1ca16c15cba1ac996b4"
}
SIZE = 67_995_625
MANIFEST_KEYS = {"model.onnx": "model_sha256", "vocab.json": "vocab_sha256", "fixtures.json": "fixtures_sha256"}

def validate(read):
    manifest = json.loads(read("manifest.json").decode("utf-8"))
    if manifest.get("version") != 1 or manifest.get("model") != "v7.2" or manifest.get("checkpoint_sha256") != CHECKPOINT:
        raise ValueError("Unexpected NLU manifest/checkpoint")
    if manifest.get("model_bytes") != SIZE or manifest.get("fixture_count") != 32:
        raise ValueError("Unexpected model size or fixture count")
    for name, expected in EXPECTED.items():
        data = read(name)
        if hashlib.sha256(data).hexdigest() != expected or manifest.get(MANIFEST_KEYS[name]) != expected:
            raise ValueError(f"{name}: frozen SHA-256 mismatch")
        if name == "model.onnx" and len(data) != SIZE:
            raise ValueError("Unexpected model byte count")
        if name == "fixtures.json" and len(json.loads(data)) != 32:
            raise ValueError("Fixture count mismatch")
    if not read("LICENSE.txt").strip():
        raise ValueError("BERTino attribution/license missing")
    print("PASS: frozen MotoNLU V7.2 INT8 bundle (67,995,625 bytes, 32 fixtures)")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    if args.apk:
        with zipfile.ZipFile(args.apk) as apk:
            names = apk.namelist()
            for name in ("manifest.json", "LICENSE.txt", *EXPECTED):
                if names.count("assets/motonlu/" + name) != 1:
                    raise ValueError(f"Missing/duplicate APK asset: {name}")
            validate(lambda name: apk.read("assets/motonlu/" + name))
    else:
        validate(lambda name: (ASSETS / name).read_bytes())

if __name__ == "__main__":
    main()
