import csv
import io
import subprocess
import sys
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path

CLI = Path(__file__).resolve().parents[1] / "tools" / "import_sleep_backup.py"
HEADER = ["Id", "Tz", "From", "To", "Hours", "Snore", "Noise", "Comment", "Geo", "23:45"]


def session(record_id, snore="", hours="7.25"):
    return [record_id, "Etc/UTC", "01. 02. 2025 23:45", "02. 02. 2025 7:00",
            hours, snore, "0.5", "OMIT,\nthis synthetic comment", "OMIT_GEO", "2.5"]


class ImportBackupTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.out = self.folder / "private.csv"

    def backup(self, name, rows, member="sleep-export.csv", duplicate_member=False):
        stream = io.StringIO(newline="")
        csv.writer(stream).writerows(rows)
        path = self.folder / name
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
            archive.writestr(member, "\ufeff" + stream.getvalue())
            archive.writestr("prefs.xml", "OMIT_PREFS")
            archive.writestr("alarms.json", "OMIT_ALARMS")
            archive.writestr("audio/sample.wav", "OMIT_AUDIO")
            if duplicate_member:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    archive.writestr(member, stream.getvalue())
        return path

    def cli(self, *archives):
        return subprocess.run([sys.executable, str(CLI), "--output", str(self.out),
                               *map(str, archives)], capture_output=True, text=True)

    def results(self):
        with self.out.open(newline="", encoding="utf-8") as stream:
            return list(csv.DictReader(stream))

    def test_repeated_headers_noise_row_allowlist_and_statuses(self):
        archive = self.backup("test.zip", [
            HEADER, session("1738453500000", "-1"), ["", "", "", "", "", "", "", "", "", "3.5"],
            HEADER, session("1738539900000", "0"),
            HEADER, session("1738626300000", ""),
            HEADER, session("1738712700000", "19.25"),
        ])
        run = self.cli(archive)
        self.assertEqual(run.returncode, 0, run.stderr)
        self.assertEqual(run.stdout.strip(), "Imported 4 sleep records")
        out = self.results()
        self.assertEqual([r["snore_status"] for r in out],
                         ["detected", "missing", "none_detected", "off"])
        self.assertEqual(out[0]["snore_raw_unit_unverified"], "19.25")
        self.assertEqual(out[0]["wake_date"], "2025-02-02")
        self.assertEqual(out[0]["end_local"], "2025-02-02T07:00")
        self.assertNotIn("OMIT", self.out.read_text())

    def test_archive_order_is_explicit_and_deduplicates(self):
        first = self.backup("a.zip", [HEADER, session("1738453500000", "-1")])
        second = self.backup("b.zip", [HEADER, session("1738453500000", "0")])
        run = self.cli(first, second, second)
        self.assertEqual(run.returncode, 0, run.stderr)
        self.assertEqual(len(self.results()), 1)
        self.assertEqual(self.results()[0]["snore_status"], "none_detected")

    def test_duplicate_member_is_rejected(self):
        archive = self.backup("duplicate.zip", [HEADER, session("1738453500000")],
                              duplicate_member=True)
        self.assertEqual(self.cli(archive).returncode, 1)
        self.assertFalse(self.out.exists())

    def test_nested_member_and_non_zip_are_rejected(self):
        archive = self.backup("nested.zip", [HEADER, session("1738453500000")],
                              member="nested/sleep-export.csv")
        junk = self.folder / "malformed.zip"
        junk.write_text("OMIT_ARCHIVE_CONTENT")
        for path in (archive, junk):
            run = self.cli(path)
            self.assertEqual(run.returncode, 1)
            self.assertNotIn("OMIT", run.stderr)
            self.assertFalse(self.out.exists())

    def test_conflicting_duplicate_in_same_archive_aborts(self):
        archive = self.backup("ambiguous.zip", [HEADER, session("1738453500000", "0"),
                              HEADER, session("1738453500000", "1")])
        run = self.cli(archive)
        self.assertEqual(run.returncode, 1)
        self.assertIn("conflicting record ID", run.stderr)
        self.assertFalse(self.out.exists())

    def test_invalid_number_aborts_without_disclosure(self):
        archive = self.backup("test.zip", [HEADER, session("1738453500000", "=OMIT_FORMULA")])
        run = self.cli(archive)
        self.assertEqual(run.returncode, 1)
        self.assertNotIn("OMIT", run.stderr)
        self.assertFalse(self.out.exists())

    def test_existing_output_is_not_overwritten(self):
        archive = self.backup("test.zip", [HEADER, session("1738453500000")])
        self.out.write_text("existing")
        self.assertEqual(self.cli(archive).returncode, 1)
        self.assertEqual(self.out.read_text(), "existing")

    def test_truncated_summary_does_not_leave_partial_output(self):
        archive = self.backup("test.zip", [HEADER, session("1738453500000"), HEADER])
        self.assertEqual(self.cli(archive).returncode, 1)
        self.assertFalse(self.out.exists())


if __name__ == "__main__":
    unittest.main()
