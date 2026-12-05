#!/usr/bin/env python3
"""Stage an opt-in local Maven AAR from Valhalla Mobile 0.6.6 and verified JNI builds."""
import argparse
import copy
import hashlib
import io
import os
from pathlib import Path
import tempfile
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

GROUP = "io.github.rallista"
MODULE = "valhalla-mobile"
OFFICIAL = "0.6.6"
EXPERIMENT = "0.6.6-moto-abbd278e"
MAVEN_PATH = "io/github/rallista/valhalla-mobile"
URL = f"https://repo.maven.apache.org/maven2/{MAVEN_PATH}/{OFFICIAL}/{MODULE}-{OFFICIAL}"
HASHES = {
    "arm64-v8a": "4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c",
    "x86_64": "1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e",
}
LIB = "libvalhalla-wrapper.so"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def source(local, suffix):
    if local is not None:
        return local.read_bytes()
    with urllib.request.urlopen(f"{URL}.{suffix}", timeout=90) as response:
        return response.read()


def prepare(artifacts, output, aar=None, pom=None):
    replacements = {}
    for abi, expected in HASHES.items():
        data = (artifacts / abi / LIB).read_bytes()
        if sha(data) != expected:
            raise ValueError(f"{abi}: SHA256 does not match the tested native build")
        replacements[f"jni/{abi}/{LIB}"] = data

    original_aar = source(aar, "aar")
    original_pom = source(pom, "pom")
    print("Official AAR SHA256:", sha(original_aar))
    print("Official POM SHA256:", sha(original_pom))
    root = ET.fromstring(original_pom)
    ns = "{http://maven.apache.org/POM/4.0.0}" if root.tag.startswith("{") else ""
    if root.tag != ns + "project":
        raise ValueError("Invalid Maven POM")
    for key, expected in (("groupId", GROUP), ("artifactId", MODULE), ("version", OFFICIAL)):
        if root.findtext(ns + key) != expected:
            raise ValueError(f"Unexpected Maven {key}")
    root.find(ns + "version").text = EXPERIMENT
    if ns:
        ET.register_namespace("", ns[1:-1])
    # Parse/re-serialize the POM to remove the Gradle metadata redirect marker;
    # all original dependency elements are retained. The local variant uses POM only.
    new_pom = ET.tostring(root, encoding="utf-8", xml_declaration=True)

    target = output / MAVEN_PATH / EXPERIMENT
    target.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target) as tmp:
        staged = Path(tmp) / f"{MODULE}-{EXPERIMENT}.aar"
        with zipfile.ZipFile(io.BytesIO(original_aar)) as original:
            names = original.namelist()
            if len(names) != len(set(names)):
                raise ValueError("Duplicate entries in original AAR")
            if not {"classes.jar", "AndroidManifest.xml", *replacements}.issubset(names):
                raise ValueError("Original AAR lacks expected classes, manifest or native ABI")
            if original.testzip() is not None:
                raise ValueError("Corrupt original AAR")
            with zipfile.ZipFile(staged, "w") as modified:
                for entry in original.infolist():
                    name = entry.filename
                    modified.writestr(copy.copy(entry), replacements.get(name, original.read(entry)))
            with zipfile.ZipFile(staged) as modified:
                if modified.testzip() is not None or modified.namelist() != names:
                    raise ValueError("Invalid staged AAR")
                for name in names:
                    expected = replacements.get(name, original.read(name))
                    if modified.read(name) != expected:
                        raise ValueError(f"Unexpected modified entry: {name}")
        pom_path = Path(tmp) / f"{MODULE}-{EXPERIMENT}.pom"
        pom_path.write_bytes(new_pom)
        print("Experimental AAR SHA256:", sha(staged.read_bytes()))
        os.replace(staged, target / staged.name)
        os.replace(pom_path, target / pom_path.name)
    print("Staged:", target)
    print("Use Gradle property motoValhallaNextRepo =", output.resolve())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifacts", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--aar", type=Path, help="Optional official Maven 0.6.6 AAR")
    parser.add_argument("--pom", type=Path, help="Optional official Maven 0.6.6 POM")
    args = parser.parse_args()
    prepare(args.artifacts, args.output, args.aar, args.pom)


if __name__ == "__main__":
    main()
