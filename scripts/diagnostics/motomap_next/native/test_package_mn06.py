import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import zipfile
import package_mn06 as p


class PackageTests(unittest.TestCase):
    def make_base(self, folder):
        base, pom, native = (folder / n for n in ("frozen.aar", "frozen.pom", "new.so"))
        with zipfile.ZipFile(base, "w") as z:
            for name, data in {"classes.jar": b"classes", "AndroidManifest.xml": b"manifest",
                               p.ARM: b"original-arm", p.X86: b"original-x86"}.items():
                z.writestr(name, data)
        pom.write_bytes(b"pom")
        native.write_bytes(b"new-arm-with-mn06")
        return base, pom, native

    def test_only_arm_replaced(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            base, pom, native = self.make_base(folder)
            out = folder / "out" / "generated.aar"
            with patch.multiple(p, BASE_AAR_SHA=p.sha(base.read_bytes()), BASE_POM_SHA=p.sha(pom.read_bytes()),
                                BASE_ARM_SHA=p.sha(b"original-arm"), BASE_X86_SHA=p.sha(b"original-x86")), \
                 patch.object(p, "audit_native", return_value={"elf_16k": True}):
                before = base.read_bytes()
                p.pack(base, pom, native, folder, out)
                self.assertEqual(before, base.read_bytes())
                with zipfile.ZipFile(out) as z:
                    self.assertEqual(z.read(p.X86), b"original-x86")
                    self.assertEqual(z.read(p.ARM), native.read_bytes())
                    self.assertEqual(z.read("classes.jar"), b"classes")
                self.assertTrue(out.with_suffix(".json").is_file())

    def test_reject_wrong_original(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            base, pom, native = self.make_base(folder)
            with self.assertRaisesRegex(ValueError, "Unexpected frozen AAR"):
                p.pack(base, pom, native, folder, folder / "bad.aar")

    def test_reject_missing_binary_jni(self):
        missing = "Java_com_motogps_android_map_next_Mn06Native_readWindowBinary"
        self.assertIn(missing, p.MORE_JNI)
        before = {"Java_old"}
        after = before | (p.MORE_JNI - {missing})
        with patch.object(p, "run", side_effect=lambda tool, flag, path:
            "Machine: AArch64" if flag == "-h" else
            " LOAD 0x0 0x0 0x0 0x100 0x100 R E 0x4000" if flag == "-lW" else
            "(SONAME) Library soname: [libvalhalla-wrapper.so]"), \
            patch.object(p, "jni", side_effect=[before, after]):
            with self.assertRaisesRegex(ValueError, "MN06 JNI entry points missing"):
                p.audit_native(Path("/llvm"), Path("/old"), Path("/new"))

    def test_reject_abi_loss(self):
        native = Path("/new")
        old = Path("/old")
        dirs = Path("/llvm")
        with patch.object(p, "run", side_effect=lambda tool, flag, path:
            "Machine: AArch64" if flag == "-h" else
            " LOAD 0x0 0x0 0x0 0x100 0x100 R E 0x4000" if flag == "-lW" else
            "(SONAME) Library soname: [libvalhalla-wrapper.so]"), \
            patch.object(p, "jni", side_effect=[{"Java_old"}, p.MORE_JNI]):
            with self.assertRaisesRegex(ValueError, "Original wrapper JNI lost"):
                p.audit_native(dirs, old, native)


if __name__ == "__main__":
    unittest.main()
