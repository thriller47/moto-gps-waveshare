"""Host filesystem fixture; no adb/device or network."""
import pathlib
import subprocess
import tempfile
import unittest

HELPER = pathlib.Path(__file__).resolve().parents[1] / "scripts/diagnostics/online_only.sh"

class OnlineOnlyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        (self.root / "files").mkdir()
        (self.root / "cache").mkdir()

    def call(self, operation, volume="internal", success=True, session="20270102-100000-001"):
        p = subprocess.run(["sh", str(HELPER), operation, volume, session],
                           cwd=self.root, capture_output=True, text=True)
        self.assertEqual(p.returncode == 0, success, p.stdout + p.stderr)
        return p.stdout

    def data(self, path, value):
        p = self.root / path
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(value)

    def test_roundtrip_internal(self):
        for path in ["files/maps/a", "files/routing/tar", "files/photon/db",
                     "files/road-dna/db", "files/road-index/db", "files/speedpack/db",
                     "files/motomap-next/delta", "cache/osmdroid/tile"]:
            self.data(path, "old")
        self.data("files/nlu/model", "voice")
        self.data("shared_prefs/config.xml", "prefs")
        self.call("stato")
        self.assertFalse((self.root / ".moto-online-test").exists())
        self.call("preflight")
        self.call("isola")
        self.assertIn("ISOLATO", self.call("stato"))
        self.assertFalse((self.root / "files/maps").exists())
        self.assertFalse((self.root / "files/motomap-next").exists())
        self.assertEqual((self.root / "files/nlu/model").read_text(), "voice")
        self.assertEqual((self.root / "shared_prefs/config.xml").read_text(), "prefs")
        self.data("files/maps/a", "new")
        self.data("files/osmdroid/tile", "newly created")
        self.call("restore-check")
        self.call("ripristina")
        self.assertEqual((self.root / "files/maps/a").read_text(), "old")
        self.assertEqual((self.root / "files/routing/tar").read_text(), "old")
        self.assertFalse((self.root / "files/osmdroid").exists())
        arch = self.root / ".moto-online-retained-20270102-100000-001/generated"
        self.assertEqual((arch / "files_maps/a").read_text(), "new")
        self.assertEqual((arch / "files_osmdroid/tile").read_text(), "newly created")
        self.call("isola", session="20270102-100001-001")
        self.call("ripristina", session="20270102-100001-001")

    def test_external_roundtrip(self):
        self.data("routing/valhalla_tiles.tar", "old")
        self.data("motomap-next/delta", "original delta")
        self.data("unrelated/data", "keep")
        self.call("isola", "external")
        self.assertFalse((self.root / "routing").exists())
        self.assertFalse((self.root / "motomap-next").exists())
        self.data("routing/test", "new")
        self.call("ripristina", "external")
        self.assertEqual((self.root / "routing/valhalla_tiles.tar").read_text(), "old")
        self.assertEqual((self.root / "motomap-next/delta").read_text(), "original delta")
        self.assertEqual((self.root / "unrelated/data").read_text(), "keep")

    def test_interrupted_isolation_or_restore(self):
        self.data("files/maps/a", "old maps")
        self.data("files/routing/a", "old routing")
        self.call("isola")
        state = self.root / ".moto-online-test"
        (state / "isolated").unlink()
        # Simulate one path still live (or already restored) when interrupted.
        (state / "original/files_routing").rename(self.root / "files/routing")
        self.data(".moto-online-test/generated/files_maps/new", "already quarantined")
        self.call("ripristina")
        self.assertEqual((self.root / "files/maps/a").read_text(), "old maps")
        self.assertEqual((self.root / "files/routing/a").read_text(), "old routing")

    def test_conflict_rejected_without_overwrite(self):
        self.data("files/maps/a", "old")
        self.call("isola")
        self.data("files/maps/a", "live")
        self.data(".moto-online-test/generated/files_maps/a", "new")
        self.call("restore-check", success=False)
        self.call("ripristina", success=False)
        self.assertEqual((self.root / "files/maps/a").read_text(), "live")
        self.assertEqual((self.root / ".moto-online-test/original/files_maps/a").read_text(), "old")

    def test_held_v4_and_symlink(self):
        self.data("files/.mn11-packages/a", "original")
        self.call("preflight", success=False)
        (self.root / "files/.mn11-packages").rename(self.root / "files/v4-held")
        (self.root / "files/maps").symlink_to(self.root / "files/v4-held", target_is_directory=True)
        self.call("isola", success=False)
        self.assertFalse((self.root / ".moto-online-test").exists())

    def test_custom_osmdroid_guard(self):
        self.data("shared_prefs/com.motogps.android_preferences.xml",
                  '<map>\n<string name="osmdroid.cachePath">/sdcard/osmdroid/tiles</string>\n</map>')
        self.call("preflight", success=False)
        self.data("shared_prefs/com.motogps.android_preferences.xml",
                  '<map>\n<string name="osmdroid.cachePath">/storage/emulated/0/Android/data/com.motogps.android/files/osmdroid/tiles</string>\n</map>')
        self.call("preflight")

    def test_partial_journal_no_moves(self):
        self.data("files/maps/a", "old")
        (self.root / ".moto-online-test/plan").mkdir(parents=True)
        self.call("ripristina")
        self.assertEqual((self.root / "files/maps/a").read_text(), "old")

    def test_missing_original_fails_closed(self):
        self.data("files/maps/a", "old")
        self.call("isola")
        (self.root / ".moto-online-test/original/files_maps").rename(self.root / "lost")
        self.call("restore-check", success=False)
        self.assertFalse((self.root / "files/maps").exists())

    def test_missing_held_original_with_new_live_data(self):
        self.data("files/maps/a", "old")
        self.call("isola")
        (self.root / ".moto-online-test/original/files_maps").rename(self.root / "lost")
        self.data("files/maps/a", "new")
        self.call("restore-check", success=False)
        self.call("ripristina", success=False)
        self.assertEqual((self.root / "files/maps/a").read_text(), "new")

if __name__ == "__main__":
    unittest.main()
