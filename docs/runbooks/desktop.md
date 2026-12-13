# StockFlow Desktop for Windows x64

## Build and run

Use Node.js 24 and npm 11.12.1 from the repository root in PowerShell.
Run `npm ci` once after checkout. The first launch and packaging need
Internet access to download Electron and the Windows build tools.

| Command | Result |
| --- | --- |
| `npm run dev:desktop` | Build and open the desktop app. Rerun after edits. |
| `npm run build:desktop` | Build Web with Vite and compile the Electron main process. |
| `npm run package:desktop` | Build and package the x64 NSIS installer locally. |

## Install and sign in

Run `apps\desktop\release\StockFlow-Setup-0.1.0-x64.exe` from a trusted build.
This development installer is unsigned. Verify its SHA-256 before use and
follow Windows security policy. Installation is per user. Open StockFlow
from Start or the desktop. Remove it through Windows Settings > Apps.

Paste your current **QA Access Key** into the sign-in screen. Use **Sign out**
or close the window to clear the in-memory session. If the key expires, sign
out and enter a fresh one. Keep credentials out of configuration and logs.

## Backend

The packaged app uses the local Web bundle and needs no Node.js installation
or Vite server. API operations require connectivity to QA.
`STOCKFLOW_DESKTOP_ENV` defaults to `qa`, mapped to
`https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com` in
`apps/desktop/src/transport.ts`. Only QA is enabled. Changing the endpoint
requires reviewing the HTTPS allowlist and rebuilding the installer.
Updates are manual.
