#!/usr/bin/env python3
"""Replace only the ARM64 JNI entry of the pinned frozen AAR for debug MN06.
No bytes in third_party are modified. Verify original JNI ABI and ELF layout.
"""
import argparse
import copy
import hashlib
import json
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

BASE_AAR_SHA = "7ff84efd0a7e9889c59cd9c1b4e5489e79bbd4e77b43e651d1c4792c8045e7ee"
BASE_POM_SHA = "e3132863c23db476d2c8c396834e955930585708ceacb89e82e84a146beb4da2"
BASE_ARM_SHA = "4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c"
BASE_X86_SHA = "1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e"
ARM = "jni/arm64-v8a/libvalhalla-wrapper.so"
X86 = "jni/x86_64/libvalhalla-wrapper.so"
MORE_JNI = {
    "Java_com_motogps_android_map_next_Mn06Native_" + name
    for name in ("openReader", "readWindow", "readWindowBinary", "closeReader")
}
WRAPPER = "d03c3f51925f9e0211013a6e90a69dd216654810"
ENGINE = "abbd278e78696df3ddb40388db770369ba7d7d19"
VCPKG = "9eec002df1cd109f8f104cd966a763daf9751489"
NDK = "29.0.14206865"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def need(ok, msg):
    if not ok:
        raise ValueError(msg)


def run(tool, *args):
    return subprocess.check_output([str(tool), *map(str, args)], text=True)


def jni(tool, path):
    return {line.split()[0] for line in run(tool, "-D", "--defined-only", "--format=posix", path).splitlines()
            if line.split() and (line.startswith("Java_") or line.startswith("JNI_On"))}


def needed(tool, path):
    return set(re.findall(r"\(NEEDED\).*?\[([^\]]+)\]", run(tool, "-dW", path)))


def audit_native(bin_dir, old, new):
    readelf = bin_dir / "llvm-readelf"
    nm = bin_dir / "llvm-nm"
    hdr = run(readelf, "-h", new)
    need(re.search(r"Machine:\s*AArch64", hdr) is not None, "MN06 ELF not AArch64")
    loads = [line.split() for line in run(readelf, "-lW", new).splitlines()
             if line.lstrip().startswith("LOAD ")]
    need(loads and all(int(row[-1], 0) >= 16384 and
                      (int(row[1], 0)-int(row[2], 0)) % 16384 == 0 for row in loads),
         "MN06 native ELF not 16 KiB aligned")
    d = run(readelf, "-dW", new)
    need(re.search(r"\(SONAME\).*?\[libvalhalla-wrapper\.so\]", d) is not None,
         "unexpected MN06 native SONAME")
    before, after = jni(nm, old), jni(nm, new)
    need(before and before <= after, "Original wrapper JNI lost: " + repr(sorted(before-after)))
    need(MORE_JNI <= after, "MN06 JNI entry points missing")
    need(needed(readelf, new) <= needed(readelf, old), "New shared library dependency; inspect manually")
    return {"original_jni_count": len(before), "new_jni_count": len(after),
            "needed": sorted(needed(readelf, new)), "elf_16k": True}


def check_pair(base, result, native):
    with zipfile.ZipFile(base) as a, zipfile.ZipFile(result) as b:
        names = a.namelist()
        need(len(names) == len(set(names)) and names == b.namelist(), "AAR entry mismatch")
        need(b.testzip() is None, "corrupt generated AAR")
        for name in names:
            need(b.read(name) == (native if name == ARM else a.read(name)), "Unexpected AAR change " + name)


def pack(base, pom, native, bin_dir, out):
    need(sha(base.read_bytes()) == BASE_AAR_SHA, "Unexpected frozen AAR")
    need(sha(pom.read_bytes()) == BASE_POM_SHA, "Unexpected frozen POM")
    data = native.read_bytes()
    need(data and sha(data) != BASE_ARM_SHA, "MN06 wrapper not rebuilt")
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        tmp = Path(tmp)
        old = tmp / "old.so"
        stage = tmp / out.name
        with zipfile.ZipFile(base) as a:
            need(a.testzip() is None and len(a.namelist()) == len(set(a.namelist())),
                 "Invalid frozen AAR")
            need(sha(a.read(ARM)) == BASE_ARM_SHA and sha(a.read(X86)) == BASE_X86_SHA,
                 "Original AAR ABI pins mismatch")
            old.write_bytes(a.read(ARM))
            checks = audit_native(bin_dir, old, native)
            with zipfile.ZipFile(stage, "w") as b:
                for entry in a.infolist():
                    b.writestr(copy.copy(entry), data if entry.filename == ARM else a.read(entry))
        check_pair(base, stage, data)
        meta = {"schema": "mn06-wrapper-debug-1", "wrapper": WRAPPER, "engine": ENGINE,
                "vcpkg": VCPKG, "ndk": NDK, "base_aar_sha256": BASE_AAR_SHA,
                "arm64_sha256": sha(data), "x86_64_sha256": BASE_X86_SHA,
                "aar_sha256": sha(stage.read_bytes()), "native_audit": checks,
                "mn06_abi": "arm64-v8a", "mn07_wire": "mn07-le-v1"}
        # Manifest is the last publication. Gradle also tracks both outputs.
        stage.replace(out)
        manifest = out.with_suffix(".json")
        staged_manifest = tmp / manifest.name
        staged_manifest.write_text(json.dumps(meta, indent=2) + "\n")
        staged_manifest.replace(manifest)
    print(json.dumps(meta, indent=2))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for key in ("base", "pom", "native", "llvm-bin", "out"):
        p.add_argument("--"+key, required=True, type=Path)
    a = p.parse_args()
    pack(a.base, a.pom, a.native, a.llvm_bin, a.out)


if __name__ == "__main__":
    main()
