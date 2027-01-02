#!/usr/bin/env python3
"""Tests check_export.py against an export written by the app's own exporter.

    ./gradlew :app:testDebugUnitTest
    python3 tools/verify/test_check_export.py app/build/synthetic-export
"""
import json
import os
import shutil
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_export  # noqa: E402

FIXTURE = None


class CheckExport(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.export = os.path.join(self.tmp.name, "export")
        shutil.copytree(FIXTURE, self.export)

    def path(self, name):
        return os.path.join(self.export, name)

    def cut(self, name):
        with open(self.path(name), "r+b") as handle:
            handle.truncate(os.path.getsize(self.path(name)) * 2 // 3)

    def test_lists_walks_areas_voice_links_and_measurements(self):
        report = check_export.check(self.export)
        self.assertEqual([], report["problems"])
        (walk,) = report["walks"]
        self.assertEqual("walk-1", walk["id"])
        self.assertEqual(3, walk["track_points"])
        items = {i["id"]: i for i in walk["items"]}
        self.assertEqual("Room r1", items["gate"]["area"])
        self.assertEqual(("Yard", "chosen"), (items["v1"]["area"], items["v1"]["area_reason"]))
        self.assertEqual("corrected", items["v1"]["transcript"])
        self.assertEqual("ok", items["v1"]["media"])
        self.assertNotIn("p2", items)
        (measured,) = report["measurements"]
        self.assertEqual((4.2, "m", "tape", "Observer A", 0.05), tuple(measured[k] for k in ("value", "unit", "method", "observer", "uncertainty_m")))
        text = check_export.text_report(report)
        self.assertIn("WHOLE", text)
        self.assertNotIn("0.7004", text)

    def test_cut_short_files_are_found(self):
        for name in ("events.jsonl", "track.csv", "media/manifest.csv", "media/p1.jpg", "export.json", "land.kml"):
            with self.subTest(name):
                shutil.rmtree(self.export)
                shutil.copytree(FIXTURE, self.export)
                self.cut(name)
                self.assertFalse(check_export.check(self.export)["whole"])

    def test_an_older_export_falls_back_to_the_readme(self):
        os.remove(self.path("export.json"))
        report = check_export.check(self.export)
        self.assertTrue(report["whole"])
        self.assertEqual(1, len(report["notes"]))
        self.cut("track.csv")
        self.assertFalse(check_export.check(self.export)["whole"])

    def test_withheld_is_not_missing_and_not_a_fault_but_absent_is(self):
        with open(self.path("media/manifest.csv"), newline="") as handle:
            manifest = handle.read()
        os.remove(self.path("export.json"))
        os.remove(self.path("media/p1.jpg"))
        self.assertFalse(check_export.check(self.export)["whole"])
        lines = [l.replace(",ok", ",withheld") if l.startswith("media/p1.jpg,") else l for l in manifest.split("\r\n")]
        with open(self.path("media/manifest.csv"), "w", newline="") as handle:
            handle.write("\r\n".join(lines))
        report = check_export.check(self.export)
        self.assertTrue(report["whole"], report["problems"])
        self.assertEqual(1, report["media"]["withheld"])

    def test_a_zip_reads_the_same_and_a_cut_zip_does_not_read(self):
        archive = shutil.make_archive(os.path.join(self.tmp.name, "copy"), "zip", self.tmp.name, "export")
        self.assertTrue(check_export.check(archive)["whole"])
        with open(archive, "r+b") as handle:
            handle.truncate(os.path.getsize(archive) // 2)
        self.assertRaises(check_export.Unreadable, check_export.check, archive)
        self.assertEqual(2, check_export.main([archive]))

    def test_checking_changes_nothing(self):
        def snapshot():
            return {os.path.join(d, f): os.stat(os.path.join(d, f)).st_mtime_ns for d, _, files in os.walk(self.export) for f in files}

        before = snapshot()
        check_export.check(self.export)
        self.assertEqual(before, snapshot())


if __name__ == "__main__":
    if len(sys.argv) < 2 or not os.path.isdir(sys.argv[1]):
        sys.exit("Give the synthetic export the unit tests wrote: app/build/synthetic-export")
    FIXTURE = sys.argv.pop(1)
    unittest.main()
