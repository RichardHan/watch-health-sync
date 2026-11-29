# WATCH-001: Automatic Galaxy Watch health summaries

## Goal
Build an Android app that combines data from two Samsung Galaxy Watches used in rotation with the same phone. No daily app launch or manual export. The primary release gate is automatic, verified delivery to a private Google Sheet selected by the user. The first release covers steps, work-hour heart rate, and nightly sleep. Any AI access requires separate authorization.

## Pull request roadmap
1. **This PR: design and synthetic-data acceptance criteria.** No APK, external writes, or real health data.
2. **PR 2: synthetic end-to-end Sheets prototype (R1).** Start with a fake health data source. After one-time file selection, an Android background job writes summaries to one private test spreadsheet, reads them back, and proves repeat runs do not create duplicate rows. No real health-data export in this PR.
3. **PR 3: production-source and background sync validation (R1).** Connect Health Connect for steps, heart rate, and sleep. Verify both watch models, background reads, source attribution, offline recovery, and revoked permissions. Enable real exports only after explicit user configuration. CSV/Drive backup is optional follow-up, not a release gate.
4. **PR 4: Samsung stress history and source validation (R2).** Test parsing and deduplication with synthetic archives. Keep automatic stress sync blocked unless a supported source can be verified.
5. **PR 5: Wear OS IBI collection and HRV (R3).** Validate signal quality, battery impact, and offline recovery on one supported watch before testing two-watch rotation.

## Android CI and APK delivery (required in PR 2)
- Add a GitHub Actions workflow for pull requests, pushes to the default branch, and manual runs. Use the checked-in Gradle Wrapper, a pinned supported JDK, and the Android SDK versions declared by the project. Keep the default token read-only and do not run untrusted PR code with secrets.
- Run `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug`. Fail the job if checks fail or the APK is missing. Upload the debug APK as a run artifact, with the commit SHA in the artifact name for traceability.
- CI uses synthetic fixtures only. Do not embed real health data, spreadsheet IDs, OAuth credentials, or release signing keys in artifacts or logs. No Play Store deployment, signed release, or public GitHub Release is in scope.
- Acceptance: a run on the implementation PR is green and its artifact can be downloaded and installed on a test device. Installation and background sync on the target phone are separate checks; a green build does not prove either.

## One sync pipeline, multiple sources
- After initial setup and per-type consent, collect, backfill, and sync supported data automatically. No third-party sync app or daily manual measurements or exports. A measurement available only on demand does not meet the automation requirement.
- **Phone path:** Galaxy Watch → Samsung Health → Health Connect → on-device summaries → private Google Sheet. If Samsung Health has records that did not reach Health Connect, evaluate the Samsung Health Data SDK as a fallback in the same app. Developer-mode tests do not establish production or long-term background access. Use one source per record; do not add overlapping totals from two sources.
- **Optional watch path:** Add a Wear OS module for new inter-beat interval (IBI) measurements or other signals not available to the phone. Buffer readings on the watch and send them into the same phone pipeline. Verify model support, battery use, background behavior, and reconnect recovery. Do not promise gap-free, all-day collection.
- Automatically sync only authorized data types with a verified source. Start with steps, heart rate, and sleep. Validate other types such as blood oxygen and skin temperature separately for each model and source. Mark unsupported data explicitly; missing values are blank, not zero.
- Success means that the next scheduled run writes data without opening the app and verifies the result by reading it back. Show the last successful sync, source, and any data gap. If permissions are revoked or Android force-stop blocks sync, report the recovery step instead of claiming success.

## Requirements and acceptance criteria
| ID | Feature | Acceptance |
|---|---|---|
| R1 | **Automatic daily sync and optional backup.** Schedule steps, heart rate, and sleep updates to one private Sheet. Support structured CSV export and optional scheduled backup to a user-selected private Drive location. Authorize Sheets and Drive backup separately; Sheets sync does not depend on CSV. | With ordinary app closure, temporary network loss, or reboot, sync catches up when background execution is available. Late records update existing rows. Report measurement time, last successful sync, and permission or sync gaps. |
| R2 | **Samsung's native stress scores.** Preserve source, timestamp, and reported value. Parse, validate, and deduplicate an existing Samsung Health export for one-time backfill. Ongoing automatic ingestion remains a requirement, but no supported public source has been verified. | Import only recognized fields. Unknown formats are reported and not guessed. Reimporting the same archive does not duplicate records. Manual backfill does not satisfy automatic sync, and HRV is not a substitute for Samsung's score. |
| R3 | **Inter-beat intervals and HRV.** Collect IBI with the app's Wear OS module on supported watches. Record time, source, and sample validity. Queue offline data on the watch, transfer after reconnect, and calculate HRV trends on the phone. Sync summaries automatically; keep raw IBI local unless the user explicitly exports it. | Verify calculations and deduplication with synthetic sequences. Test on-device signal quality, background restrictions, motion artifacts, missing data, watch rotation, and battery impact. Leave HRV blank when there are not enough valid intervals. Do not derive HRV from BPM or label it as Samsung stress. |

## Aggregation and Sheets behavior
- **Work hours:** Set work hours explicitly without reading location or work calendars. Each 30-minute bucket includes start/end time, median heart rate, sample count, steps, source attribution status, and update time. Use one verified heart-rate source per bucket; do not mix both watches.
- **Sleep and daily summaries:** Assign sleep crossing midnight to the wake date. Include start, end, and duration; include stages, nighttime heart rate, and HRV only when supported and verified.
- Bucket by local date and time (initial setting: Asia/Taipei). Upsert sleep by wake date and work summaries by date and bucket. Recompute the last three days to catch late data. Deduplicate overlapping sleep and verify step aggregation when rotating watches. Attribute a watch only when metadata supports it; otherwise show unknown.
- Request per-type and background-read permissions at setup. Use Google's per-file `drive.file` authorization for Sheets. Check uncertain writes before retrying and preserve manually entered columns. Stop writing after authorization is revoked; reconnection requires user action. Verify ordinary app closure separately from Android force-stop; scheduling is not real-time.
- Do not commit raw health records, device serial numbers, credentials, private spreadsheet IDs, or OAuth secrets. Do not log raw health values. Use synthetic test fixtures in the public repository.

## What is worth building after the first write
1. **Reliable sync status:** Show last successful upload, last measurement time, record coverage by metric, and whether the issue is a missing reading, lost permission, offline queue, or a failed write.
2. **One useful weekly view:** Separate configured work hours and sleep; compare this week with the prior week for work-hour heart rate, steps, and sleep duration. Show sample coverage, and distinguish missing values from zero. Keep source labels only when verified.
3. **Later, after coverage is proven:** Add optional HRV on supported watches and a read-only AI view with separate authorization. Do not block automatic Sheets delivery on either. Keep native Samsung stress sync explicitly blocked until a supported source is verified.

## Optional Sleep as Android summaries via Google Sheets (R5)
- Leave Sleep as Android and its existing SleepCloud sync unchanged. WATCH-001 consumes sleep and snoring summaries from a separately selected private Google Sheet. Do not use a SleepCloud login link, token, direct API, or on-device app access for this input.
- Verify source freshness independently. Backup activity in Drive or SleepCloud does not prove that Google Sheets is updated. An archived import is not ongoing sync; an automated upstream update must be verified before calling this source current. If the source is stale, keep existing results, show the last available wake date, and leave subsequent snoring fields blank.
- Join sessions by overlapping timestamps and local wake date; keep Galaxy Watch sleep metrics and Sleep as Android snoring separately sourced. Never sum both apps' sleep durations. Preserve missing or disabled detection separately from measured zero and do not convert source values to minutes without verifying the unit.
- Do not read unrelated spreadsheet tabs or upload raw sound, tags, comments, location, settings, or alarms. Test duplicate sessions, late updates, ambiguous overlaps, access revocation, and stale data with synthetic rows. This input does not block core Sheets delivery.

## Optional calendar overlay (R4, after Sheets)
- Keep Google Sheets as the source of truth. Calendar is off by default and does not affect Sheets sync. After separate opt-in, create an unshared secondary calendar such as `Health Timeline` using the `calendar.app.created` scope. The user can display it alongside their agenda. Never write to primary, work, or shared calendars.
- Start with user-defined time windows such as a presentation, a workout, or a night of sleep. Aggregate heart rate and available activity or sleep only within that window; show coverage and leave missing metrics blank. Time alignment does not imply the event caused any change.
- Use a neutral event title, a private event that does not block availability, no guests or reminders, and by default only a link to the user's private Sheet. Detailed metrics in the event description require a second explicit choice. Do not upload raw health readings, copy an existing event title, or include guest, meeting, or location details.
- Optionally match existing events by start and end time in a later mode. Require separate read-only consent; explain that the OAuth scope can cover all calendars, then limit the app to the user-enabled calendar and selected time window. No write access to those source calendars. Without this consent, time windows are explicitly selected and no agenda is read.
- Keep a stable event ID per window and update the same event on retries or late data. If calendar access is revoked or the destination becomes shared, stop Calendar writes without interrupting Sheets. Verify with synthetic data that duplicate runs, timezone boundaries, overlapping events, no-data windows, and revoked access behave correctly.

## Synthetic-data test cases
| Scenario | Expected outcome |
|---|---|
| Watch A during work, watch B during sleep | Correct work buckets and sleep rows; do not guess missing attribution. |
| Sleep crosses midnight or overlaps across sources | Use the wake date; count the same sleep segment once. |
| Late heart-rate data, network loss, or reboot | Update the original bucket after recovery; no duplicate rows. |
| Permission is missing or revoked | Stop affected reads or outbound sync without broadening access. |
| Missing HRV or heart-rate samples | Leave the relevant value blank; do not invent a stress score. |
| An API times out after accepting a write | Read back before retrying; do not blindly append. |
| Background upload to a user-selected private test spreadsheet | Using synthetic data only, verify by reading the destination after a scheduled run while the app is not open. Run the same batch again and confirm exactly one row per date or work bucket. Verify a late record updates that row and manual columns remain unchanged. |
| App is closed, background execution is restricted, or Android force-stops it | Record each behavior separately; do not treat any scenario as verified before testing. |

## Open questions
Verify both watch models, whether both sync to the same phone, device attribution in each source, continuous heart-rate delays, and HRV availability. Start with synthetic data; no screenshots or real health samples are needed.

## References
- [Sleep as Android history provider](https://www.sleep.urbandroid.org/docs/devs/content_provider_api.html), [Drive backup](https://www.sleep.urbandroid.org/docs/services/backup_data.html), and [CSV fields](https://www.sleep.urbandroid.org/docs/devs/csv.html)
- [Google Calendar API scopes](https://developers.google.com/workspace/calendar/api/auth) and [event creation](https://developers.google.com/workspace/calendar/api/v3/reference/events/insert)
- [Samsung Health and Health Connect](https://developer.samsung.com/health/health-connect-faq.html)
- [Samsung Health Data SDK: data types](https://developer.samsung.com/health/data/guide/features/data-types.html)
- [Samsung Health Sensor SDK](https://developer.samsung.com/health/sensor/guide/introduction.html)
- [Samsung Health personal data download](https://www.samsung.com/us/support/answer/ANS10001379/) (manual history export)
- [Android Health Connect aggregation and background reads](https://developer.android.com/health-and-fitness/health-connect/aggregate-data)
- [Health Connect record metadata](https://developer.android.com/reference/kotlin/androidx/health/connect/client/records/metadata/Metadata)
- [Google Sheets API: scopes and per-file authorization](https://developers.google.com/workspace/sheets/api/scopes)
- [Google Sheets API: update](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets.values/update) and [read back](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets.values/get)
- [Android WorkManager: scheduling and constraints](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
- [Google Picker for Android](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker#use_the_google_picker_with_android_apps)
