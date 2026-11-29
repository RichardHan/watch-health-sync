# WATCH-001: Sleep backup importer

This offline tool turns explicitly supplied Sleep as Android/SleepCloud backup ZIPs
into a minimized CSV suitable for manual import to a private Google Sheet. The
backup may have been downloaded from Drive, but the tool does not access Drive,
SleepCloud, Google Sheets, or any network service.

From the repository root, with Python 3.9 or later:

```sh
python3 tools/import_sleep_backup.py older.zip newer.zip --output /path/to/private/sleep-summary.csv
python3 -m unittest discover -s tests
```

Pass files from oldest to newest; a later input wins if it repeats a record ID
from an earlier input. A conflicting duplicate in the same archive is rejected.
The output is sorted by descending numeric record ID. The output path must be
new and on a filesystem that supports hard links. Keep archives and output
outside the checkout; never commit personal exports or upload them to CI.

The only supported input ZIP format has one root `sleep-export.csv` member. The
tool understands repeated record headers and skips optional noise time-series
rows. It does not extract the archive or use alarm, preferences, audio, location,
comment, or waveform fields. Invalid inputs fail before creating the output.
Input limits are 16 archives, 32 MiB per ZIP/expanded CSV, and 100,000 distinct
records in total.

The output includes local start/end times as captured, local wake date, source
timezone, source-reported sleep duration in hours, and the raw app-reported
snoring and optional noise values. It does not convert the snoring value to
minutes or infer a diagnosis. `snore_status` is `off` for -1, `none_detected` for
zero, `detected` for positive values, `missing` for no value, and `unknown` for
any other negative value. Preserve the ID column as text if importing into
another tool; it is the deduplication key.

Automatic backup retrieval, Sheet updates, Android integration, and matching
these rows to watch sessions are outside this PR. Tests use generated synthetic
archives only.

References: [Sleep as Android backup guide](https://www.sleep.urbandroid.org/docs/services/backup_data.html)
and [CSV format](https://www.sleep.urbandroid.org/docs/devs/csv.html).
