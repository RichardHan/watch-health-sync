"""Normalize explicitly provided Sleep as Android backup ZIPs without network access."""

import argparse
import csv
import io
import os
import re
import sys
import tempfile
import zipfile
import zlib
from datetime import datetime
from decimal import Decimal
from pathlib import Path

MEMBER = "sleep-export.csv"
LIMIT = 32 * 1024 * 1024
MAX_BACKUPS = 16
MAX_RECORDS = 100_000
REQUIRED = {"Id", "From", "To", "Tz", "Hours"}
FIELDS = ("record_id", "wake_date", "start_local", "end_local", "timezone",
          "sleep_hours", "snore_raw_unit_unverified", "snore_status", "noise_raw")
ID = re.compile(r"[0-9]{12,14}\Z")
NUMBER = re.compile(r"-?[0-9]{1,12}(?:\.[0-9]{1,12})?\Z")
ZONE = re.compile(r"(?:[A-Za-z][A-Za-z0-9_+-]*(?:/[A-Za-z0-9_+-]+)+|(?:UTC|GMT)(?:[+-][0-9]{1,2}(?::[0-9]{2})?)?)\Z")


class InvalidBackup(Exception):
    """Safe diagnostic with no backup contents or paths."""


def local_time(value):
    for pattern in ("%d. %m. %Y %H:%M", "%d.%m.%Y %H:%M"):
        try:
            return datetime.strptime(value, pattern)
        except ValueError:
            continue
    raise InvalidBackup("unsupported local date/time format")


def numeric(value, *, required=False):
    value = value.strip()
    if not value and not required:
        return ""
    if not NUMBER.fullmatch(value):
        raise InvalidBackup("missing or invalid numeric summary value")
    return value


def summarize(row):
    start, end = local_time(row["From"]), local_time(row["To"])
    tz = row["Tz"].strip()
    if len(tz) > 100 or not ZONE.fullmatch(tz):
        raise InvalidBackup("unsupported timezone format")
    duration = numeric(row["Hours"], required=True)
    if Decimal(duration) < 0:
        raise InvalidBackup("negative sleep duration")
    snore = numeric(row.get("Snore", ""))
    if not snore:
        status = "missing"
    else:
        n = Decimal(snore)
        status = "off" if n == -1 else "none_detected" if n == 0 else "detected" if n > 0 else "unknown"
    return (row["Id"], end.date().isoformat(), start.isoformat(timespec="minutes"),
            end.isoformat(timespec="minutes"), tz, duration, snore, status,
            numeric(row.get("Noise", "")))


def parse_csv(stream):
    header = None
    pending = False
    trailing = 0
    rows = {}
    for row in csv.reader(stream, strict=True):
        if not row or not any(row):
            continue
        if row[0] == "Id":
            if pending:
                raise InvalidBackup("record header has no summary row")
            if not REQUIRED.issubset(row) or any(row.count(k) != 1 for k in REQUIRED):
                raise InvalidBackup("unsupported summary header")
            if any(row.count(k) > 1 for k in ("Snore", "Noise")):
                raise InvalidBackup("ambiguous summary header")
            header, pending, trailing = row, True, 0
            continue
        if pending or (header and ID.fullmatch(row[0])):
            if not ID.fullmatch(row[0]) or len(row) <= max(header.index(k) for k in REQUIRED):
                raise InvalidBackup("invalid summary row")
            result = summarize(dict(zip(header, row)))
            if result[0] in rows and rows[result[0]] != result:
                raise InvalidBackup("conflicting record ID within one archive")
            rows[result[0]] = result
            if len(rows) > MAX_RECORDS:
                raise InvalidBackup("record limit exceeded")
            pending, trailing = False, 0
            continue
        if not header or trailing >= 1 or row[0].strip():
            raise InvalidBackup("unexpected CSV row")
        trailing += 1  # Discard the optional noise time-series row.
    if not header or pending or not rows:
        raise InvalidBackup("archive has no complete records")
    return rows


def read_backup(path):
    try:
        with Path(path).open("rb") as data:
            if os.fstat(data.fileno()).st_size > LIMIT:
                raise InvalidBackup("ZIP exceeds the input size limit")
            with zipfile.ZipFile(data) as archive:
                members = [m for m in archive.infolist() if m.filename == MEMBER]
                if len(members) != 1 or members[0].file_size > LIMIT:
                    raise InvalidBackup("expected one bounded root sleep-export.csv")
                with archive.open(members[0]) as member:
                    raw = member.read(LIMIT + 1)
                if len(raw) > LIMIT:
                    raise InvalidBackup("CSV exceeds the expanded size limit")
                return parse_csv(io.StringIO(raw.decode("utf-8-sig"), newline=""))
    except (OSError, zipfile.BadZipFile, RuntimeError, NotImplementedError,
            UnicodeError, csv.Error, EOFError, zlib.error) as err:
        raise InvalidBackup("unreadable or malformed ZIP/CSV") from err


def write_new_csv(destination, rows):
    # Publish only a complete output and do not replace an existing path.
    path = Path(destination)
    fd, temp = tempfile.mkstemp(prefix=".watch-sleep-", dir=path.parent)
    try:
        with os.fdopen(fd, "w", newline="", encoding="utf-8") as stream:
            out = csv.writer(stream)
            out.writerow(FIELDS)
            out.writerows(rows)
        os.link(temp, path)
    finally:
        os.unlink(temp)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archives", nargs="+", help="ZIPs in oldest-to-newest precedence order")
    parser.add_argument("--output", required=True, help="new private output CSV path")
    args = parser.parse_args()
    if len(args.archives) > MAX_BACKUPS:
        parser.error("too many archives")
    merged = {}
    for index, path in enumerate(args.archives, start=1):
        try:
            merged.update(read_backup(path))
        except InvalidBackup as err:
            print(f"Backup {index}: {err}", file=sys.stderr)
            return 1
        if len(merged) > MAX_RECORDS:
            print("Combined record limit exceeded", file=sys.stderr)
            return 1
    try:
        write_new_csv(args.output, (merged[key] for key in sorted(merged, key=int, reverse=True)))
    except OSError:
        print("Could not create a new output file; no existing file was replaced", file=sys.stderr)
        return 1
    print(f"Imported {len(merged)} sleep records")
    return 0


if __name__ == "__main__":
    sys.exit(main())
