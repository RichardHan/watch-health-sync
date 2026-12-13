# Watch Health Sync

An Android prototype for syncing summaries from two Galaxy Watches used in rotation. This first build uses synthetic steps, heart rate and sleep data. It requests no health or sensor permissions. The planned real-data integration is described in [WATCH-001](https://github.com/RichardHan/watch-health-sync/pull/1).

## Try the debug APK

1. Download the APK artifact from a successful **Android debug APK** GitHub Actions run, extract the ZIP, and install `app-debug.apk` on Android 12 or later. GitHub requires sign-in for artifact downloads. Each CI run uses a new debug signing certificate. For repeated OAuth tests, use local builds signed with the same local debug keystore.
2. Open **Watch Health Sync** to see three completed days of sample steps, heart rate and sleep for Asia/Taipei. The local preview works without an account.
3. For live Sheets testing, complete the Google setup below. Create a blank, private spreadsheet you own. Tap **Choose private test sheet**, select the file, and wait for **Verified 6 sample rows**. The app adds a tab named **Synthetic summaries**. Keep columns A–H for the app. Use I onwards for your own notes.
4. Add a note in I2 and tap **Sync now** again. Check that the same six data rows remain and the note survives. Tap **Test sync in 1 minute**, leave the app using Home, and check that the last verified time advances when you return. Android may defer work when offline or idle. Daily work is scheduled separately. Force-stopping the app in system settings suspends Android background work until you reopen it.
5. On the following Taipei day, yesterday’s previous work bucket changes from 240 to 252 steps and two new rows appear. A sleep session spanning midnight uses its wake date. To reset the prototype and choose another destination, clear its Android app storage. Existing rows stay in the Sheet.

## Google setup for live testing

In a Google Cloud project you control, enable the Google Sheets, Drive and Google Picker APIs. Configure the OAuth consent screen with the per-file `https://www.googleapis.com/auth/drive.file` scope and add your account as a test user if the app is in external testing. Create an **Android OAuth client** for package `dev.watchhealth.sync` and the SHA-1 of the certificate signing the exact APK you install. No client secret or spreadsheet ID belongs in the app. Find the APK certificate with Android SDK Build Tools:

```sh
apksigner verify --print-certs app-debug.apk
```

If authorization fails, check this registration, the selected Google account and Google Play services. The worker only writes to an owner-only spreadsheet. A shared or trashed destination pauses writes. Restore access and pick the sheet again to resume. See [Android authorization](https://developer.android.com/identity/authorization) and [Google Picker for Android](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker).

## Build

Use JDK 17, platform `platforms;android-37.0` and Build Tools 37.0.0.

```sh
./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions runs the same checks for PRs, pushes to main, and manual runs from the default branch after merge.
