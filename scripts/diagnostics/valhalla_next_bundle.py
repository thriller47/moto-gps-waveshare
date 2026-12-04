#!/usr/bin/env python3
"""Stage and verify the frozen pilot AAR, POM, native notices and APK."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

from prepare_valhalla_next import HASHES, LIB, EXPERIMENT, MAVEN_PATH, MODULE

ROOT = Path(__file__).resolve().parents[2]
BUNDLE = ROOT / "third_party/valhalla-next"
MAVEN = Path("maven") / MAVEN_PATH / EXPERIMENT
AAR = MAVEN / f"{MODULE}-{EXPERIMENT}.aar"
POM = MAVEN / f"{MODULE}-{EXPERIMENT}.pom"
ASSETS = Path("assets/valhalla-next-licenses")
MANIFEST = "SHA256SUMS"
ENGINE = "abbd278e78696df3ddb40388db770369ba7d7d19"
VCPKG = "9eec002df1cd109f8f104cd966a763daf9751489"
NDK = "29.0.14206865"
NOTICE_NAME = re.compile(r"^(licen[cs]e|copying|notice|copyright|authors)([._-].*)?$", re.I)
# Only these pinned, reviewed test-only repositories are excluded from
# runtime notice collection. They are not compiled or distributed in the AAR.
# Keep the exact revisions in provenance; never exempt an arbitrary test path.
TEST_DATA_ONLY = {
    "third_party/libosmium/test/data-tests/osm-testdata": "ecfdeb0d5ffcfcb60939651d517d5d7d1bb041a3",
    "third_party/vtzero/test/mvt-fixtures": "a351144a7aa6ca4b826295cd4454cd4ce3a6f71f",
    "third_party/vtzero/test/mvt-fixtures/vector-tile-spec": "452ef14841f3e1288de8b355f722682b63c1b13f",
}


def need(ok, message):
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def git(path, *args):
    return subprocess.check_output(["git", "-C", str(path), *args], text=True).strip()


def members(root):
    return sorted(p.relative_to(root).as_posix() for p in root.rglob("*")
                  if p.is_file() and p.relative_to(root).as_posix() != MANIFEST)


def native_check(z, prefix, exact=False):
    expected = {f"{prefix}/{abi}/{LIB}": digest for abi, digest in HASHES.items()}
    names = z.namelist()
    need(len(names) == len(set(names)), "Duplicate ZIP entries")
    if exact:
        actual = {name for name in names if name.startswith(prefix + "/") and name.endswith("/" + LIB)}
        need(actual == set(expected), "Incorrect Valhalla APK ABIs")
    for path, digest in expected.items():
        need(path in names and sha(z.read(path)) == digest, f"Native SHA256 mismatch: {path}")
        print("PASS:", path)


def verify(bundle=BUNDLE, apk=None):
    need((bundle / MANIFEST).is_file(), "Missing frozen Valhalla Next bundle")
    pins = {}
    for line in (bundle / MANIFEST).read_text(encoding="utf-8").splitlines():
        digest, sep, path = line.partition("  ")
        need(sep and re.fullmatch(r"[a-f0-9]{64}", digest) and path not in pins,
             "Invalid or duplicate manifest entry")
        pins[path] = digest
    need(sorted(pins) == members(bundle), "Bundle file list differs from manifest")
    need({AAR.as_posix(), POM.as_posix(), (ASSETS / "PROVENANCE.json").as_posix(),
          (ASSETS / "wrapper/LICENSE.md").as_posix(),
          (ASSETS / "engine/COPYING").as_posix()}.issubset(pins), "Incomplete bundle")
    for path, digest in pins.items():
        need(sha((bundle / path).read_bytes()) == digest, f"SHA256 mismatch: {path}")
    pom = ET.parse(bundle / POM).getroot()
    ns = "{http://maven.apache.org/POM/4.0.0}" if pom.tag.startswith("{") else ""
    for key, value in (("groupId", "io.github.rallista"), ("artifactId", MODULE), ("version", EXPERIMENT)):
        need(pom.findtext(ns + key) == value, f"Invalid POM {key}")
    with zipfile.ZipFile(bundle / AAR) as z:
        need(z.testzip() is None and "classes.jar" in z.namelist(), "Invalid frozen AAR")
        native_check(z, "jni")
    provenance = json.loads((bundle / ASSETS / "PROVENANCE.json").read_text(encoding="utf-8"))
    need(provenance["engine_commit"] == ENGINE and provenance["vcpkg_commit"] == VCPKG
         and provenance["ndk_revision"] == NDK and provenance["native_sha256"] == HASHES
         and provenance["wrapper_tag"] == "0.6.6"
         and provenance["aar_sha256"] == pins[AAR.as_posix()]
         and provenance["pom_sha256"] == pins[POM.as_posix()],
         "Incorrect provenance")
    for triplet in ("arm64-android", "x64-android"):
        prefix = ASSETS / "vcpkg" / triplet
        required = {prefix / p / "copyright" for p in ("protobuf", "abseil", "lz4", "rapidjson")}
        required.add(prefix / "installed-status.txt")
        need({p.as_posix() for p in required}.issubset(pins), f"Incomplete notices: {triplet}")
    need(any(p.startswith((ASSETS / "ndk").as_posix() + "/") for p in pins), "Missing NDK notices")
    if apk is not None:
        with zipfile.ZipFile(apk) as z:
            native_check(z, "lib", exact=True)
            actual_abis = {n.split("/")[1] for n in z.namelist()
                           if n.startswith("lib/") and n.endswith(".so")}
            need(actual_abis == set(HASHES), "Unexpected APK native ABIs")
            for path, digest in pins.items():
                if path.startswith(ASSETS.as_posix() + "/"):
                    need(path in z.namelist() and sha(z.read(path)) == digest,
                         f"Missing/modified APK notice: {path}")
    print(f"PASS: frozen Valhalla Next {EXPERIMENT}, {len(pins)} verified files")


def copy_file(source, dest):
    need(source.is_file() and source.stat().st_size > 0, f"Missing file: {source}")
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, dest)


def collect_tracked_notices(source, dest):
    count = 0
    for name in git(source, "ls-files", "-z").split("\0"):
        p = Path(name)
        if name and NOTICE_NAME.fullmatch(p.name) and (source / p).is_file():
            copy_file(source / p, dest / p)
            count += 1
    return count


def stage(experiment, local_maven, ndk, bundle=BUNDLE):
    need(not bundle.exists(), f"Destination already exists: {bundle}; do not overwrite a frozen revision")
    engine = experiment / "src/valhalla"
    vcpkg = experiment / "vcpkg"
    need(git(experiment, "describe", "--tags", "--exact-match") == "0.6.6", "Wrong wrapper tag")
    need(git(engine, "rev-parse", "HEAD") == ENGINE, "Wrong engine commit")
    need(git(vcpkg, "rev-parse", "HEAD") == VCPKG, "Wrong vcpkg commit")
    for checkout in (experiment, engine, vcpkg):
        need(not git(checkout, "status", "--porcelain", "--untracked-files=no", "--ignore-submodules=all"),
             f"Tracked source changes in {checkout.name}")
    submodules = git(engine, "submodule", "status", "--recursive")
    need(submodules and all(line.lstrip() and not line.lstrip().startswith(("-", "+", "U"))
                            for line in submodules.splitlines()), "Uninitialized or changed engine submodules")
    ndk_properties = (ndk / "source.properties").read_text(encoding="utf-8")
    need(any(line.strip() == f"Pkg.Revision = {NDK}" for line in ndk_properties.splitlines()),
         "Wrong NDK version")
    bundle.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=bundle.parent) as tmp:
        staged = Path(tmp) / "bundle"
        for path in (AAR, POM):
            copy_file(local_maven / path.relative_to("maven"), staged / path)
        notices = staged / ASSETS
        copy_file(experiment / "LICENSE.md", notices / "wrapper/LICENSE.md")
        copy_file(engine / "COPYING", notices / "engine/COPYING")
        collect_tracked_notices(engine, notices / "engine")
        for line in submodules.splitlines():
            fields = line.strip().split()
            path = Path(fields[1])
            sub = engine / path
            need(not git(sub, "status", "--porcelain", "--untracked-files=no", "--ignore-submodules=all"),
                 f"Tracked changes in submodule {path}")
            if TEST_DATA_ONLY.get(path.as_posix()) == fields[0]:
                # osm-testdata explicitly grants public-domain use in README.
                # mvt-fixtures declares ISC in package.json, but includes real
                # world tiles; neither it nor its spec checkout is shipped.
                if path.as_posix() == "third_party/libosmium/test/data-tests/osm-testdata":
                    copy_file(sub / "README.md", notices / "engine" / path / "README.md")
                print(f"PASS: pinned test-only repository excluded: {path}")
                continue
            count = collect_tracked_notices(sub, notices / "engine" / path)
            need(count > 0, f"No tracked notice in {path}; review license manually")
        for abi, triplet in (("arm64-v8a", "arm64-android"), ("x86_64", "x64-android")):
            installed = experiment / "build/android" / abi / "wrapper/vcpkg_installed"
            share = installed / triplet / "share"
            copyrights = sorted(share.glob("*/copyright"))
            found = {p.parent.name for p in copyrights}
            need({"protobuf", "abseil", "lz4", "rapidjson"}.issubset(found)
                 and any(p.startswith("boost-") for p in found),
                 f"Incomplete vcpkg target copyrights: {triplet}")
            for p in copyrights:
                copy_file(p, notices / "vcpkg" / triplet / p.parent.name / "copyright")
            copy_file(installed / "vcpkg/status", notices / "vcpkg" / triplet / "installed-status.txt")
        ndk_notices = sorted(p for p in ndk.glob("NOTICE*") if p.is_file())
        llvm = ndk / "toolchains/llvm/prebuilt/linux-x86_64"
        ndk_notices += sorted(p for p in llvm.glob("NOTICE*") if p.is_file())
        need(ndk_notices, "No NDK notices found; review NDK/libc++ license files")
        for p in ndk_notices:
            copy_file(p, notices / "ndk" / p.relative_to(ndk))
        provenance = {
            "wrapper_tag": "0.6.6",
            "wrapper_commit": git(experiment, "rev-parse", "HEAD"),
            "wrapper_source": "https://github.com/Rallista/valhalla-mobile/tree/0.6.6",
            "engine_commit": ENGINE,
            "engine_source": f"https://github.com/valhalla/valhalla/tree/{ENGINE}",
            "engine_submodules": submodules.splitlines(),
            "test_data_only_submodules": TEST_DATA_ONLY,
            "vcpkg_commit": VCPKG,
            "ndk_revision": NDK,
            "native_sha256": HASHES,
            "aar_sha256": sha((staged / AAR).read_bytes()),
            "pom_sha256": sha((staged / POM).read_bytes()),
            "build": "./build.sh --android arm64-v8a; ./build.sh --android x86_64; llvm-strip --strip-unneeded",
            "packaging": "Official Maven AAR/POM 0.6.6; two JNI entries replaced, distinct POM version",
        }
        (notices / "PROVENANCE.json").write_text(json.dumps(provenance, indent=2) + "\n", encoding="utf-8")
        (staged / MANIFEST).write_text("".join(
            f"{sha((staged / path).read_bytes())}  {path}\n" for path in members(staged)),
            encoding="utf-8")
        verify(staged)
        staged.rename(bundle)
    print("Staged:", bundle)
    print("Review collected notices and provenance before committing; no Git mutation performed.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest="command", required=True)
    s = subs.add_parser("stage")
    s.add_argument("--experiment", required=True, type=Path)
    s.add_argument("--local-maven", required=True, type=Path)
    s.add_argument("--ndk", required=True, type=Path)
    v = subs.add_parser("verify")
    v.add_argument("--apk", type=Path)
    args = parser.parse_args()
    if args.command == "stage":
        stage(args.experiment, args.local_maven, args.ndk)
    else:
        verify(apk=args.apk)


if __name__ == "__main__":
    main()
