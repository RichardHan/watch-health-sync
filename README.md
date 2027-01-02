# Watch Health Sync

An Android app for syncing Galaxy Watch summaries from Samsung Health via Health Connect to an owner-only Google Sheet. The synthetic test remains separate and does not require Health Connect.

## Look and languages

Material 3 design with cards and pill buttons, light and dark theme (follows the phone). The app is in English, Traditional Chinese (zh-TW), Simplified Chinese (zh-CN) and Japanese and follows the phone's language; on Android 13+ you can also pick a language for this app alone in system settings. All words are in `app/src/main/res/values*/strings.xml`; to add a language, copy `values/strings.xml` to `values-<code>/strings.xml` and translate it. AI summaries are written in the phone's language. Button names below are the English ones.

## Connect real watch data (Android 14+ with Health Connect background reads)

1. In Android **Health Connect → App permissions → Samsung Health**, allow Samsung Health to write steps, heart rate and sleep. Open Samsung Health once after granting access and let the watch finish syncing to the phone. If Health Connect has no Samsung Health records for a metric, this app cannot recover them from the watch directly.
2. Use a **personal Google Cloud project** whose consent screen you recognize. Do not approve a company-branded or unfamiliar project for this app. Register the SHA-1 of the exact APK in that personal project; see below.
3. In **Real watch data**, tap **Allow** next to **Allow Health Connect** in **Set up** and choose **Allow all**, including background reads and **past data** (read history). Without past-data access, Health Connect only returns records from 30 days before the first permission grant. Next choose a separate owner-only Google spreadsheet under **Choose a private sheet**; do not reuse the synthetic test spreadsheet.
4. The first sync finds the oldest readable record and writes every day from there to today, a month of Health Connect reads at a time and up to a year of rows per Sheets write. Progress is saved after each verified write; a long history continues automatically in follow-up runs (about six minutes each). After that, WorkManager runs in the background at the interval chosen under **Background sync › How often to sync** (every 15 or 30 minutes, or every 1, 3 or 6 hours; one hour by default; 15 minutes is Android's minimum) with a network connection: each run rewrites today and yesterday, and the last seven days every six hours, so late watch syncs are picked up; days of the last 30 with missing data (see `missing_data` below) are read again every six hours too. Android may defer runs when the phone is idle (Doze), and an app that is rarely opened can drop to the *rare* or *restricted* standby bucket, where Android (and One UI's sleeping-apps lists) runs its background work about once a day. Under **Real watch data** the app shows when the background schedule last ran, how many times it ran in the last 24 hours, whether battery optimization is on, and the standby bucket; **Allow** next to **Run in the background** opens the system dialog to exempt the app from battery optimization. The sheet's `updated_at` only changes when a value changes, so a quiet sheet does not by itself mean the schedule stopped. Use **Sync now** to run at once (a progress bar shows the current step, such as reading Health Connect or writing and reading back the sheet, and the result line shows when it ended and whether it succeeded) and **Stop sync** or revoke Health Connect access to stop.
5. Real sync reads every data type the app lists from every app that writes to Health Connect; totals rely on Health Connect's app priority to avoid double counting. Raw heart-rate samples, exercise routes (GPS), and reproductive or sexual health data are not read or uploaded. **Check the setup › Count records** shows, on the phone only, how many records each type has in the last 30 days and the date of the oldest one.
6. Changing the private sheet or granting permissions again restarts the history pass; rows are keyed, so nothing is duplicated.

## Today's body (home screen)

The top of the home screen reads Health Connect on the phone (nothing is uploaded) and shows, in the phone's language:

- **A short summary**: how long you slept last night, compared with your own usual (the median of the 14 nights before, once at least 5 have sleep; 45 minutes or more either way counts as less or more), the lowest 30-minute heart rate while asleep, and today's steps so far.
- **Sleep**: last night's asleep time (sleep that ended today, the same wake-date rule as the sheet) as one big number, a plain word (less than usual, about usual, more than usual), a stage chart with four lanes (awake, REM, light, deep) from bedtime to wake time, and minutes per stage. Without stages only the time and bed and wake times show.
- **Heart rate**: the latest reading today, the lowest while asleep, and a 0–24 h chart with one bar per hour from lowest to highest; sleep periods have a grey background.
- **Steps**: today's steps, the average of the 6 days before, and 7 day bars.

The first time, **Allow** asks Health Connect for steps, heart rate and sleep. Cards with no data stay hidden.

### Samsung Health energy score (preview builds)

Samsung Health does not write its energy score to Health Connect. Preview (debug) builds can read it, and the skin temperature the watch measures during sleep, straight from Samsung Health with the [Samsung Health Data SDK](https://developer.samsung.com/health/data/overview.html). Samsung only answers apps it has not registered as partners while Samsung Health's developer mode is on, so this is for personal use; release builds never include it.

1. Download the SDK from Samsung's developer site and put `samsung-health-data-api-<version>.aar` in `app/libs/`. Builds without the file skip this part (`app/build.gradle`, code in `app/src/samsung/`).
2. On the phone, in Samsung Health: **⋮ > Settings > About Samsung Health**, tap the version line 10 times, open **Developer mode (Samsung Health Data SDK)**, agree, and turn on **Developer Mode for Data Read**.
3. In the app, tap **Allow** on the energy card. Allowing it walks the sheet's history once to fill `energy_score` and `skin_temp_*` into past days.

### Why there is no stress score

Samsung Health's stress reading comes from the watch's heart-rate sensor. Samsung's own help pages only say it uses "heart rate and some other factors" and that you should be still; press and independent write-ups describe it as based on heart rate variability (HRV, the small changes in time between beats), with lower HRV read as more stress. Samsung does not publish the formula, and Health Connect has no stress data type. Samsung Health also does not write HRV (`HeartRateVariabilityRmssdRecord`) to Health Connect, and HRV cannot be worked out from the ordinary heart-rate samples it does write (they are not beat-to-beat intervals). So this app cannot compute a stress score that means the same thing, and does not show one. If another app writes HRV to Health Connect, it is synced to `hrv_rmssd_avg_ms`.

## AI summary by day and by week

Tap **Open AI analysis** on the home screen. Enter an OpenAI-compatible endpoint (a base URL such as `https://api.openai.com/v1`, `https://generativelanguage.googleapis.com/v1beta/openai` or `https://openrouter.ai/api/v1`, or the full `.../chat/completions` URL), a model name and an API key, then **Save** and optionally **Test connection**. Only `https://` endpoints are accepted because the key travels in the request. The key is encrypted with an Android Keystore key and stays on the phone; it is never written to the sheet or shown again (leave the field blank to keep it, or tap **Remove key**).

Pick a day with ◀ ▶ (yesterday by default) and choose **Day** or **Week** and tap **Analyze**. The app reads the Daily tab of the private health sheet you chose under **Real watch data** (only the key column and the rows it needs), and sends the model that day's non-blank values with the 7 days before as the usual range, or the 7 days ending on that day as CSV with the 4 weeks before as the usual range. Blank values are sent as "no record", never as zero, together with `missing_data`. The answer is in the phone's language and is kept on screen until the next summary; **Copy** or **Share** copies it. It is not medical advice.

### Where the model runs

Under **AI model**, choose one:

- **This phone**: the phone's built-in model (Gemini Nano through Android AICore and ML Kit's Prompt API). Free, no key, nothing leaves the phone. Only some newer phones have it; the app offers **Download model** when the phone can fetch it. It gets a shorter prompt with the main columns only. Android may only let it run while the app is on screen.
- **My server**: an OpenAI-compatible server on your own network (Ollama `http://<pc>:11434/v1`, LM Studio, LiteLLM and so on). Plain `http://` is accepted only for local addresses (10.x, 172.16-31.x, 192.168.x, 100.64-127.x, loopback, IPv6 ULA/link-local, `.local`/`.lan`/`.home.arpa`/`.internal`), and the address is checked again after DNS before a request is sent. The key is optional.
- **Cloud**: the endpoint, model and key as before. It uses your own key and the provider may charge per summary; the app says so next to it and asks once when you pick it.

### Scheduled summaries

Two schedules are there from the start, both off: a daily summary of the day before every night at 03:00, and a weekly summary of the 7 days before on Mondays at 08:00. Tap one to change the type, time, days and condition. By default a run only starts while the phone is charging or above 90% battery; if it is not, the app looks again every 15 minutes for up to 3 hours and then skips that run and notes it under **History**. A finished summary comes as a notification and is kept in **History** (last 20). Turning a schedule on with a cloud model shows that each run may cost money. If the built-in model refuses to run in the background, the notification asks you to open the app, and tapping it makes the summary there.

### Let another AI read the sheet

**Copy prompt** copies a ready-to-paste prompt for ChatGPT, Gemini, Claude or another AI: the sheet's link, the tab layout and how to read it (blank is not zero, sleep on the wake date, time zone, no medical diagnosis). That AI needs its own access to your Google Drive (for example its Google Drive connection); the sheet itself stays owner-only.

## Sheet format (for other apps)

Dates and hours follow the phone's time zone, and every timestamp carries its UTC offset (for example `+08:00` in Taipei). Blank means no data, never zero. The first column of every tab is a unique key; rows are updated in place. Columns are only ever added on the right, never renamed. Daily is sorted by date, Hourly by hour and Events by start. The sync refuses to write when the spreadsheet is shared with other accounts; another app that reads the sheet with your own Google account works.

- **Daily**: one row per local calendar day. `date` (YYYY-MM-DD), `day_complete` (FALSE for today), `updated_at`, then `steps`, `distance_m`, `floors`, `elevation_gained_m`, `active_kcal`, `total_kcal`, `basal_kcal`, `hr_avg_bpm`, `hr_min_bpm`, `hr_max_bpm`, `hr_samples`, `resting_hr_bpm`, `hrv_rmssd_avg_ms`, `spo2_avg_pct`, `spo2_min_pct`, `respiratory_rate_avg_brpm`, `sleep_session_min`, `sleep_asleep_min`, `sleep_awake_min`, `sleep_light_min`, `sleep_deep_min`, `sleep_rem_min` (sleep counts on the wake date), `exercise_sessions`, `exercise_min`, `hydration_l`, `nutrition_kcal`, `protein_g`, `carbs_g`, `fat_g`, `weight_kg`, `body_fat_pct`, `lean_mass_kg`, `bone_mass_kg`, `body_water_mass_kg`, `height_m`, `bp_systolic_avg_mmhg`, `bp_diastolic_avg_mmhg`, `glucose_avg_mmol_l`, `body_temp_avg_c`, `basal_body_temp_avg_c`, `skin_temp_delta_avg_c`, `vo2max_ml_kg_min`, `missing_data`, `sleep_hr_avg_bpm`, `sleep_hr_min_bpm`, `resting_hr_est_bpm`, `energy_score`, `skin_temp_avg_c`, `skin_temp_min_c`, `skin_temp_max_c` (the last four straight from Samsung Health, see below). Every day from the oldest readable day has a row, even a day with no data at all. `missing_data` lists the kinds of daily watch data with no record in Health Connect that day (`steps`, `heart_rate`, `sleep`, `spo2`, `resting_hr`, `hrv`, `respiratory_rate`, `skin_temp`, separated by `;`), or `none`; a kind is only checked from the first day this phone ever provided it. A finished day with something missing is read from Health Connect again every six hours (and on **Sync now**) for 30 days, so a night Samsung Health writes late still reaches the sheet, and the phone shows which recent days miss what. Samsung Health does not write resting heart rate, HRV or respiratory rate to Health Connect, so with a Galaxy Watch `resting_hr_bpm`, `hrv_rmssd_avg_ms` and `respiratory_rate_avg_brpm` stay blank. `resting_hr_est_bpm` is the app's estimate instead: the lowest average over any 30 minutes of the sleep sessions that ended that day (at least 3 heart-rate samples). HRV cannot be worked out from heart-rate samples.
- **Hourly**: one row per local clock hour that has any reading (hours with no data have no row). `hour` (start of the hour, for example `2026-12-13T05:00:00+08:00`), `hour_complete` (FALSE for the running hour), `updated_at`, then `steps`, `distance_m`, `floors`, `elevation_gained_m`, `active_kcal`, `total_kcal`, `basal_kcal`, `hr_avg_bpm`, `hr_min_bpm`, `hr_max_bpm`, `hr_samples`, `hrv_rmssd_avg_ms`, `spo2_avg_pct`, `spo2_min_pct`, `respiratory_rate_avg_brpm`, `skin_temp_delta_avg_c`, `sleep_asleep_min`, `sleep_awake_min`, `sleep_light_min`, `sleep_deep_min`, `sleep_rem_min` (sleep minutes by clock time), `exercise_min`, `hydration_l`, `nutrition_kcal`. How often heart rate, SpO2 and HRV appear depends on how often the watch measured. Every hour is kept; only when the tab passes 200,000 rows (about 22 years, near Google Sheets' 10 million cell limit) are the oldest hours deleted.
- **Events**: one row per exercise session, sleep session and spot reading (weight, body fat, blood pressure, blood glucose, body temperature, VO2 max): `event_id` (Health Connect record id), `type`, `start`, `end`, `duration_min`, `value`, `unit`, `value2`, `unit2`, `detail` (exercise type and title, or sleep stage minutes), `source_app`.
- **Schema**: a README row (`about`) explaining the tabs and time zone, then every column above with `unit`, `description`, `source` (the Health Connect record type and how values are combined), `provided_now` (`yes` = this phone wrote a value in the last 7 days, `stopped` = only older values, `never` = no value yet, `not_permitted` = not allowed in Health Connect, `always` = keys and app columns), and `first_date` / `last_date` (first and last local date with a value). It is refreshed on every sync, so a program or AI can read the sheet without this README and skip columns this phone never fills. Columns are never deleted, because other readers find them by name. The tabs `Watch summaries` (old 3-day prototype) and `Synthetic summaries` (made-up test numbers) are listed as legacy and left in place.
- **Watch summaries**: the earlier three-day prototype tab. It is no longer updated.

## Sleep and resting heart-rate alerts

The phone notifies you when sleep or resting heart rate stays off your own usual range for 3 days in a row. Turn it on with **Turn on notifications** on the app screen; **Check now** runs the check at once. It reads Health Connect on the phone only and never reads or changes the sheet.

- Usual range: the median of the 28 days before the run; a day is off when it is further than 2 x the robust spread (1.4826 x median absolute deviation) or at least 60 minutes of sleep / 4 bpm from that median. At least 14 of the 28 days need a value.
- Sleep (`sleep_asleep_min`) alerts when much shorter or much longer; resting heart rate (`resting_hr_est_bpm`, or `resting_hr_bpm` from another app) only when higher.
- Both values count on the wake date, so last night counts as soon as the watch syncs. A day with no value breaks the run. One notification per run.
- Checked after a real sync at most every 6 hours (and after **Sync now**), once the history backfill has finished.

## Watch HRV experiment (preview builds, self-use)

Samsung Health does not share HRV or stress with other apps, so the `wear` module is a small Galaxy Watch
(Watch4 or later) app that measures inter-beat intervals itself with the Samsung Health Sensor SDK
(`HEART_RATE_CONTINUOUS` tracker), computes HRV and sends each reading to the phone app over the
Wearable Data Layer. Only preview (debug) builds take part: the watch app uses the preview package
`dev.watchhealth.sync.preview` and the same preview key, which the Data Layer requires. The Google
Play build has no Wear library and never shows the watch screen.

- **A reading:** about 90 seconds in a short foreground service, started from the watch ("Measure now"),
  from the phone ("Ask watch to measure") or by an exact alarm every 15, 30 or 60 minutes. Failed
  readings are kept too, with the reason and whether the screen was on, off or turned off.
- **HRV:** beats the watch flags as bad, beats outside 300-2000 ms, and beats more than 20% away from the
  median of their neighbours are dropped. RMSSD uses only pairs of neighbouring kept beats; SDNN and mean
  heart rate come from the kept beats. At least 30 pairs are needed (`hrv/HrvMath`).
- **Stress estimate (not medical):** the reading's log RMSSD against the median of the earlier usable
  readings of the last 14 days (at least 10), spread = 1.4826 x MAD (at least 0.15). Score = 30 - 30 x z,
  0-100: low under 40, medium 40-69, high 70+ (`hrv/Stress`).
- **Sheet:** an `HRV` tab, one row per reading, written after each successful sync.

Samsung's SDK license doesn't allow publishing the SDK here, so CI builds the watch app against a
compile-only stand-in (`samsung-sdk-stub`) and that build can't measure on a Galaxy Watch. For a real
watch APK, download the SDK from Samsung, put `samsung-health-sensor-api.aar` in `wear/libs/`
(git-ignored) and run `./gradlew :wear:assembleDebug`; the APK is `wear/build/outputs/apk/debug/wear-debug.apk`.

On the watch: turn on Developer options (Settings > About watch > Software, tap Software version 5 times),
ADB debugging and Wireless debugging; in Settings > Apps > Health Sensor Service (or Health Platform), tap
the title about 10 times, then turn on Developer mode. Pair and install from a computer on the same Wi-Fi:
`adb pair <ip>:<pair-port>`, `adb connect <ip>:<port>`, `adb install -r wear-debug.apk`.

## Try the debug APK

1. Download the APK artifact from a successful **Android debug APK** GitHub Actions run, extract the ZIP, and install `app-debug.apk` on Android 12 or later. GitHub requires sign-in for artifact downloads. Each CI run uses a new debug signing certificate. For repeated OAuth tests, use local builds signed with the same local debug keystore.
2. Open **Watch Health Sync** to see three completed days of sample steps, heart rate and sleep for the phone's time zone. The local preview works without an account.
3. For live Sheets testing, complete the Google setup below. Create a blank, private spreadsheet you own. Tap **Choose private test sheet**, select the file, and wait for **Verified 6 sample rows**. The app adds a tab named **Synthetic summaries**. Keep columns A–H for the app. Use I onwards for your own notes.
4. Add a note in I2 and tap **Sync now** again. Check that the same six data rows remain and the note survives. Tap **Test sync in 1 minute**, leave the app using Home, and check that the last verified time advances when you return. Android may defer work when offline or idle. Daily work is scheduled separately. Force-stopping the app in system settings suspends Android background work until you reopen it.
5. On the following day, yesterday’s previous work bucket changes from 240 to 252 steps and two new rows appear. A sleep session spanning midnight uses its wake date. To reset the prototype and choose another destination, clear its Android app storage. Existing rows stay in the Sheet.

## Google setup for live testing

In a Google Cloud project you control, enable the Google Sheets, Drive and Google Picker APIs. Configure the OAuth consent screen with the per-file `https://www.googleapis.com/auth/drive.file` scope and add your account as a test user if the app is in external testing. Create an **Android OAuth client** for the package and SHA-1 of the exact APK you install. Debug and CI APKs are **Watch Health Preview** with package `dev.watchhealth.sync.preview`; release builds use `io.github.richardhan.watchhealth` and need their own Android OAuth client (that package plus the SHA-1 of Play's app signing key). The app shows the installed package name and SHA-1 under **Check the setup** (developer mode, see below), with a **Copy package and SHA-1** button. Debug and CI builds are signed with the fixed preview key in `app/signing/preview-debug.keystore` (SHA-1 `27:A5:95:FE:3E:A6:99:F8:A8:3A:F8:47:AF:56:49:A3:A5:2E:0C:B3`), so one Android client covers every preview build and new APKs install over old ones. This key is public and debug-only; never use it for a release build. No client secret or spreadsheet ID belongs in the app. Find the APK certificate with Android SDK Build Tools:

```sh
apksigner verify --print-certs app-debug.apk
```

If authorization fails with `8 · INTERNAL_ERROR` or `10 · DEVELOPER_ERROR`, check this registration first, the selected Google account and Google Play services. The worker only writes to an owner-only spreadsheet. A shared or trashed destination pauses writes. Restore access and pick the sheet again to resume. See [Android authorization](https://developer.android.com/identity/authorization) and [Google Picker for Android](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker).

## Build

Use JDK 17, platform `platforms;android-37.0` and Build Tools 37.0.0.

```sh
./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions runs the same checks for PRs, pushes to main, and manual runs from the default branch after merge.

### Installing the debug preview alongside an older APK

This branch's debug APK is **Watch Health Preview** (`dev.watchhealth.sync.preview`).
It does not replace the release app `io.github.richardhan.watchhealth` or inherit its settings or permissions.
Choose **Preview real data on this phone** to check the preceding three complete
Taipei days without Google sign-in, background permission, or a spreadsheet write.
Set up Sheets only through an OAuth project you personally manage. Register the
preview package and the SHA-1 of the exact APK certificate. Preview builds use the
fixed key in `app/signing/`, so later preview APKs install over this one.

## Release build for Google Play

The public homepage and privacy policy live in `docs/` and are served by GitHub Pages (repo Settings › Pages › Deploy from a branch › `main` / `docs`):

- Homepage: https://richardhan.github.io/watch-health-sync/ (Traditional Chinese: `zh-TW/`)
- Privacy policy, for the Play listing: https://richardhan.github.io/watch-health-sync/privacy.html (Traditional Chinese: `zh-TW/privacy.html`)

The in-app **Privacy** screen has a **Full privacy policy** button that opens the page in the phone's language.


Release builds use package `io.github.richardhan.watchhealth` (the reverse of `richardhan.github.io`; a package name can't change after the first Play upload) and are signed only when these four values are set as environment variables or in `~/.gradle/gradle.properties`. No key or password belongs in this repository.

```
export WATCH_RELEASE_STORE_FILE=/path/to/upload-key.jks
export WATCH_RELEASE_STORE_PASSWORD=...
export WATCH_RELEASE_KEY_ALIAS=upload
export WATCH_RELEASE_KEY_PASSWORD=...
./gradlew :app:bundleRelease
```

The bundle is at `app/build/outputs/bundle/release/app-release.aab`. With Play App Signing, Google re-signs the app, so create a separate Android OAuth client in Google Cloud for `io.github.richardhan.watchhealth` with the SHA-1 of Play's app signing key (Play Console, App integrity), not the upload key.

Every build hides the **Check the setup** card (data inventory, Google sign-in package and SHA-1, sample-data test). To show it, open **Privacy** and tap the version line at the bottom seven times; seven more taps hide it again.

The app does not ask for the battery-optimization exemption permission. **Run in the background** opens the app's system settings, where Battery can be set to Unrestricted.
