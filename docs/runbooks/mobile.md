# StockFlow Mobile for Android

Use Node.js 24, npm 11.12.1, JDK 21, Android SDK Platform 36 and Build Tools
35.0.0. Android Studio is optional for command-line packaging. The Gradle
8.14.3 wrapper and Android Gradle Plugin 8.13.0 are part of the project.
On Windows the packaging script checks the SDK environment variables and
falls back to `$env:LOCALAPPDATA\Android\Sdk`.

## Build from the repository root

Run `npm ci` once after checkout. Choose the command that matches your goal.

| PowerShell command | Result |
| --- | --- |
| `npm run build:mobile` | Build the shared React assets and Android transport without the SDK. |
| `npm run sync:mobile` | Build and sync the bundle to the native Android project. |
| `npm run dev:mobile` | Sync and open Android Studio. Select the local variant for development. |
| `npm run package:mobile` | Build, sync and run `:app:assembleDebug` for QA. |

## Local sign-in and testing

Use the [shared client runbook](../../apps/web/README.md) for Vite, `adb reverse`,
`:app:assembleLocal` and installation. **StockFlow Local** has the application ID
`com.stockflow.mobile.local`. The development exception for loopback HTTP
is confined to that variant. Sign in with a local email and password.

## QA installation after STF-41

Wait for the new Identity and Expiration gateway routes before distributing
the updated UI. The QA packaging script still uses the HTTPS-only debug variant.

Transfer `apps\mobile\release\StockFlow-0.1.0-qa.apk` to an Android 7.0+
device with an updated Android System WebView. Verify the SHA-256 of your
build and open the APK using the device's file manager. Follow the Android
installation prompts. The debug signature is for QA only. In-place updates
require the same signing key.

Alternatively, with USB debugging enabled and the computer authorized, run

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r .\apps\mobile\release\StockFlow-0.1.0-qa.apk
```

Open StockFlow and sign in with the account for that environment. The
session stays in memory. Sign out before changing accounts.
The APK bundles the UI. It requires network access for business operations.

## Backend

`STOCKFLOW_MOBILE_ENV` defaults to `qa` at build time. The allowlist in
`apps/mobile/android/app/build.gradle` maps it to
`https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com`. Other environments
are rejected. Changing the approved endpoint requires a new APK.
Keep tokens and signing material out of configuration and source control.
