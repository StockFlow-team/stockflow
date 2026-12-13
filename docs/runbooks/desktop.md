# StockFlow Desktop for Windows x64

## Build and run

Use Node.js 24 and npm 11.12.1 from the repository root in PowerShell.
Run `npm ci` once after checkout. The first launch and packaging need
Internet access to download Electron and the Windows build tools.

| Command | Result |
| --- | --- |
| `npm run dev:desktop` | Build and open the unpackaged app against the local Vite gateway. Rerun after edits. |
| `npm run build:desktop` | Build Web with Vite and compile the Electron main process. |
| `npm run package:desktop` | Build and package the x64 NSIS installer locally. |

## Development sign-in

Follow the [shared client runbook](../../apps/web/README.md) to start the local services,
Vite and Electron. Use your local email and password. Sign out or close the
window to clear the in-memory session. The unpackaged app defaults to
`local`. The fixed loopback module is excluded from installer assets.

## Installation

Run `apps\desktop\release\StockFlow-Setup-0.1.0-x64.exe` from a trusted build.
This development installer is unsigned. Verify its SHA-256 before use and
follow Windows security policy. Installation is per user. Open StockFlow
from Start or the desktop. Remove it through Windows Settings > Apps.

## Backend

Packaged builds accept only the HTTPS QA origin configured in
`apps/desktop/src/transport.ts`. Leave `STOCKFLOW_DESKTOP_ENV` unset for
packaged builds or set it to `qa`. A local override is rejected in an installer.
The new sign-in and expiration screens require the STF-41 gateway routes
before QA distribution. Existing installers retain their original sign-in flow.
