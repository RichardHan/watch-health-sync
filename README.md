# Watch Health Sync

An Android app for syncing Galaxy Watch summaries from Samsung Health via Health Connect to an owner-only Google Sheet. The synthetic test remains separate and does not require Health Connect.

## Connect real watch data (Android 14+ with Health Connect background reads)

1. In Android **Health Connect → App permissions → Samsung Health**, allow Samsung Health to write steps, heart rate and sleep. Open Samsung Health once after granting access and let the watch finish syncing to the phone. If Health Connect has no Samsung Health records for a metric, this app cannot recover them from the watch directly.
2. Use a **personal Google Cloud project** whose consent screen you recognize. Do not approve a company-branded or unfamiliar project for this app. Register the SHA-1 of the exact APK in that personal project; see below.
3. In **Real watch data**, use **Allow Health Connect access** and grant steps, heart rate, sleep and background reads. Next choose a separate owner-only Google spreadsheet under **Choose private health sheet**; do not reuse the synthetic test spreadsheet.
4. Wait for **Verified … real daily summaries in Watch summaries**. The app reads the three most recent completed Taipei calendar days and verifies its Google Sheet write by reading the rows back. Use the app's **Sync real data now** button to retry. WorkManager schedules daily background sync with a network connection; Android may defer it. Use **Stop real sync** or revoke Health Connect access to stop future reads and exports.
5. The app uploads only daily totals and heart-rate median/sample count, not raw measurements. The sleep metric is the duration of recorded sleep sessions, not sleep-stage time. Blank means no source value. The data source is Samsung Health (which may include phone measurements); individual watches, Samsung stress score, and rhythm/ECG are not identified by this build. Columns A–H are app-managed; use columns I onward for notes.

## Try the debug APK

1. Download the APK artifact from a successful **Android debug APK** GitHub Actions run, extract the ZIP, and install `app-debug.apk` on Android 12 or later. GitHub requires sign-in for artifact downloads. Each CI run uses a new debug signing certificate. For repeated OAuth tests, use local builds signed with the same local debug keystore.
2. Open **Watch Health Sync** to see three completed days of sample steps, heart rate and sleep for Asia/Taipei. The local preview works without an account.
3. For live Sheets testing, complete the Google setup below. Create a blank, private spreadsheet you own. Tap **Choose private test sheet**, select the file, and wait for **Verified 6 sample rows**. The app adds a tab named **Synthetic summaries**. Keep columns A–H for the app. Use I onwards for your own notes.
4. Add a note in I2 and tap **Sync now** again. Check that the same six data rows remain and the note survives. Tap **Test sync in 1 minute**, leave the app using Home, and check that the last verified time advances when you return. Android may defer work when offline or idle. Daily work is scheduled separately. Force-stopping the app in system settings suspends Android background work until you reopen it.
5. On the following Taipei day, yesterday’s previous work bucket changes from 240 to 252 steps and two new rows appear. A sleep session spanning midnight uses its wake date. To reset the prototype and choose another destination, clear its Android app storage. Existing rows stay in the Sheet.

## Google setup for live testing

In a Google Cloud project you control, enable the Google Sheets, Drive and Google Picker APIs. Configure the OAuth consent screen with the per-file `https://www.googleapis.com/auth/drive.file` scope and add your account as a test user if the app is in external testing. Create an **Android OAuth client** for the package and SHA-1 of the exact APK you install. Debug and CI APKs are **Watch Health Preview** with package `dev.watchhealth.sync.preview`; release builds use `dev.watchhealth.sync`. The app shows the installed package name and SHA-1 under **Real watch data**, with a **Copy package and SHA-1** button. Debug and CI builds are signed with the fixed preview key in `app/signing/preview-debug.keystore` (SHA-1 `27:A5:95:FE:3E:A6:99:F8:A8:3A:F8:47:AF:56:49:A3:A5:2E:0C:B3`), so one Android client covers every preview build and new APKs install over old ones. This key is public and debug-only; never use it for a release build. No client secret or spreadsheet ID belongs in the app. Find the APK certificate with Android SDK Build Tools:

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
It does not replace `dev.watchhealth.sync` or inherit its settings or permissions.
Choose **Preview real data on this phone** to check the preceding three complete
Taipei days without Google sign-in, background permission, or a spreadsheet write.
Set up Sheets only through an OAuth project you personally manage. Register the
preview package and the SHA-1 of the exact APK certificate. Preview builds use the
fixed key in `app/signing/`, so later preview APKs install over this one.
