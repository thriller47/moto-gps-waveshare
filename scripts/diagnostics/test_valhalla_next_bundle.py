import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import valhalla_next_bundle as b


class ValhallaNextBundleTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name) / "bundle"
        self.native = {"arm64-v8a": b"arm-fixture", "x86_64": b"x64-fixture"}
        pins = {k: b.sha(v) for k, v in self.native.items()}
        p = patch.object(b, "HASHES", pins)
        p.start()
        self.addCleanup(p.stop)
        self.write(b.POM, f"<project><groupId>io.github.rallista</groupId>"
                   f"<artifactId>{b.MODULE}</artifactId><version>{b.EXPERIMENT}</version></project>".encode())
        (self.root / b.AAR).parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(self.root / b.AAR, "w") as z:
            z.writestr("classes.jar", b"fixture")
            for abi, data in self.native.items():
                z.writestr(f"jni/{abi}/{b.LIB}", data)
        for path in ("wrapper/LICENSE.md", "engine/COPYING", "ndk/NOTICE"):
            self.write(b.ASSETS / path, b"license fixture")
        for triplet in ("arm64-android", "x64-android"):
            prefix = b.ASSETS / "vcpkg" / triplet
            self.write(prefix / "installed-status.txt", b"status fixture")
            for package in ("protobuf", "abseil", "lz4", "rapidjson"):
                self.write(prefix / package / "copyright", b"license fixture")
        provenance = dict(engine_commit=b.ENGINE, vcpkg_commit=b.VCPKG,
                          ndk_revision=b.NDK, native_sha256=pins, wrapper_tag="0.6.6",
                          aar_sha256=b.sha((self.root / b.AAR).read_bytes()),
                          pom_sha256=b.sha((self.root / b.POM).read_bytes()))
        self.write(b.ASSETS / "PROVENANCE.json", json.dumps(provenance).encode())
        self.manifest()

    def write(self, name, data):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def manifest(self):
        self.write(b.MANIFEST, "".join(
            f"{b.sha((self.root / p).read_bytes())}  {p}\n"
            for p in b.members(self.root)).encode())

    def apk(self, bad_abi=False, missing_notice=False):
        path = Path(self.temp.name) / "test.apk"
        with zipfile.ZipFile(path, "w") as z:
            for abi, data in self.native.items():
                z.writestr(f"lib/{abi}/{b.LIB}", data)
            if bad_abi:
                z.writestr(f"lib/armeabi-v7a/{b.LIB}", b"wrong")
            for name in b.members(self.root):
                if name.startswith(b.ASSETS.as_posix() + "/") and not (
                        missing_notice and name.endswith("engine/COPYING")):
                    z.writestr(name, (self.root / name).read_bytes())
        return path

    def test_only_exact_test_fixture_is_exempt(self):
        path = "third_party/libosmium/test/data-tests/osm-testdata"
        self.assertEqual(b.TEST_DATA_ONLY[path], "ecfdeb0d5ffcfcb60939651d517d5d7d1bb041a3")
        self.assertEqual(b.TEST_DATA_ONLY["third_party/vtzero/test/mvt-fixtures"],
                         "a351144a7aa6ca4b826295cd4454cd4ce3a6f71f")
        self.assertEqual(b.TEST_DATA_ONLY["third_party/vtzero/test/mvt-fixtures/vector-tile-spec"],
                         "452ef14841f3e1288de8b355f722682b63c1b13f")
        self.assertNotIn("third_party/vtzero", b.TEST_DATA_ONLY)
        self.assertNotIn("third_party/libosmium", b.TEST_DATA_ONLY)
        self.assertNotIn("third_party/other/test/data-tests/osm-testdata", b.TEST_DATA_ONLY)

    def test_valid_bundle_and_apk(self):
        b.verify(self.root, self.apk())

    def test_changed_notice_fails(self):
        self.write(b.ASSETS / "engine/COPYING", b"changed")
        with self.assertRaisesRegex(ValueError, "SHA256 mismatch"):
            b.verify(self.root)

    def test_unexpected_abi_fails(self):
        with self.assertRaisesRegex(ValueError, "Incorrect Valhalla APK ABIs"):
            b.verify(self.root, self.apk(bad_abi=True))

    def test_missing_apk_notice_fails(self):
        with self.assertRaisesRegex(ValueError, "Missing/modified APK notice"):
            b.verify(self.root, self.apk(missing_notice=True))

    def test_native_pin_independent_of_manifest(self):
        with zipfile.ZipFile(self.root / b.AAR, "w") as z:
            z.writestr("classes.jar", b"fixture")
            for abi in self.native:
                z.writestr(f"jni/{abi}/{b.LIB}", b"not tested")
        self.manifest()
        with self.assertRaisesRegex(ValueError, "Native SHA256 mismatch"):
            b.verify(self.root)
