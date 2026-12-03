# Path: desktop/tests/test_smart_rename.py
# Purpose: Verify Smart Rename analysis, transfers, collisions, and durable undo.
# Last changed: 2026-12-03, add regression and 400-file batch tests.
import errno
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from kp_file_manager.smart_rename import SmartRename, analyze, clean


class SmartRenameTests(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "source"
        self.dest = self.root / "dest"
        self.source.mkdir()
        self.dest.mkdir()
        self.journal = self.root / "history.json"

    def make(self, name, data=b"audio"):
        path = self.source / name
        path.write_bytes(data)
        return path

    def test_frequency_strict_threshold_and_extensions(self):
        for name in ("Site Alpha.MP3", "Site Beta.mp3", "Site Gamma.mp3", "Delta.flac", "Epsilon.wav", "Rare Zeta.mp3", "Rare Theta.mp3", "Eta.mp3", "Kappa.mp3", "Lambda.mp3"):
            self.make(name)
        plan, flags, total = analyze(self.source)
        self.assertEqual(10, total)
        self.assertIn(("site", 3, 10), flags)
        self.assertNotIn(("rare", 2, 10), flags)
        self.assertEqual({"Alpha.MP3", "Beta.mp3", "Gamma.mp3"}, {r.target.name for r in plan})

    def test_cleanup_protects_title_and_versions(self):
        self.assertEqual("Love (Live Remix)", clean("Love_(Live Remix)_[Official_Audio]", set()))
        self.assertEqual("Midnight", clean("www.example.com - Midnight [320kbps]", set()))
        self.assertEqual("The Night", clean("The Night", {("the",), ("night",)}))
        self.assertEqual("Official Audio", clean("Official Audio", set()))
        self.assertEqual("Song 2", clean("Song_2", {("song",)}))

    def test_collision_preview_and_restart_undo(self):
        first = self.make("Sunrise [Official Audio].MP3", b"one")
        second = self.make("Sunrise [Official Video].MP3", b"two")
        (self.dest / "Sunrise.MP3").write_bytes(b"existing")
        plan, _, _ = analyze(self.source, self.dest)
        self.assertEqual(2, len(plan))
        self.assertEqual(2, len({r.target.name.casefold() for r in plan}))
        self.assertEqual((2, []), SmartRename(self.journal).apply(plan))
        self.assertEqual(b"existing", (self.dest / "Sunrise.MP3").read_bytes())
        self.assertEqual((2, []), SmartRename(self.journal).undo())
        self.assertEqual(b"one", first.read_bytes())
        self.assertEqual(b"two", second.read_bytes())

    def test_changed_source_and_new_destination_are_not_overwritten(self):
        first = self.make("Alpha [Official Audio].mp3")
        self.make("Beta [Official Audio].mp3")
        plan, _, _ = analyze(self.source, self.dest)
        first.write_bytes(b"changed")
        (self.dest / "Beta.mp3").write_bytes(b"existing")
        count, errors = SmartRename(self.journal).apply(plan)
        self.assertEqual(0, count)
        self.assertEqual(2, len(errors))
        self.assertEqual(b"changed", first.read_bytes())
        self.assertEqual(b"existing", (self.dest / "Beta.mp3").read_bytes())

    def test_undo_collision_retained_for_retry_and_cross_device_copy(self):
        original = self.make("Title [Official Audio].flac", b"content")
        plan, _, _ = analyze(self.source, self.dest)
        with patch("kp_file_manager.smart_rename.os.link", side_effect=OSError(errno.EXDEV, "cross-device")):
            self.assertEqual((1, []), SmartRename(self.journal).apply(plan))
        original.write_bytes(b"new file")
        count, errors = SmartRename(self.journal).undo()
        self.assertEqual(0, count)
        self.assertEqual(1, len(errors))
        self.assertEqual(b"new file", original.read_bytes())
        original.unlink()
        self.assertEqual((1, []), SmartRename(self.journal).undo())
        self.assertEqual(b"content", original.read_bytes())

    def test_400_file_batch_progress_and_undo(self):
        for i in range(400):
            self.make(f"Publisher - Track_{i:03d} [Official Audio].MP3", str(i).encode())
        progress = []
        plan, flags, count = analyze(self.source, progress=lambda n, t, _: progress.append((n, t)))
        self.assertEqual(400, count)
        self.assertEqual(400, len(plan))
        self.assertIn(("publisher", 400, 400), flags)
        self.assertEqual((800, 800), progress[-1])
        self.assertEqual((400, []), SmartRename(self.journal).apply(plan))
        self.assertEqual((400, []), SmartRename(self.journal).undo())
        self.assertEqual(400, len(list(self.source.iterdir())))


if __name__ == "__main__":
    unittest.main()
