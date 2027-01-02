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

Packaged builds accept only the HTTPS QA origin of `QA_ORIGIN` in
`apps/desktop/src/transport.ts`. Leave `STOCKFLOW_DESKTOP_ENV` unset for
packaged builds or set it to `qa`. A local override is rejected in an installer.

## Change the address of QA

A new QA account has a new address, so the installers of the previous one stop
working. Do this once, after the [first deployment](qa-deployment.md#first-deployment) passes its smoke test.

1. Read the address. It has no slash at the end.

   ```powershell
   terraform "-chdir=infrastructure\terraform\environments\qa" output -raw web_url
   ```

2. Put it between the quotes of `QA_ORIGIN` in `apps/desktop/src/transport.ts`. It is the only place, and the tests
   read it from there.
3. Run the tests and build the installer.

   ```powershell
   npm run lint --workspace=desktop
   npm run test --workspace=desktop
   npm run package:desktop
   Get-FileHash apps\desktop\release\StockFlow-Setup-0.1.0-x64.exe
   ```

4. Install it, register a user and create a product. Then share the installer with its SHA-256.

The change goes to `develop` in a pull request like any other. Change the mobile address in the same one.
