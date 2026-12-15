# StockFlow shared client runbook

Web, Electron and Android use the same React bundle, types and API client. Use Node.js 24, npm 11.12.1, JDK 21 and Docker Desktop with Linux containers. Run `npm ci` once at the repository root after checkout.

## Local development

In PowerShell, start the four services and the loopback gateway. For a fresh checkout, first follow the [Identity and Expiration image build instructions](../../docs/runbooks/expiration-management.md#start-locally). Keep the existing Compose volumes and ignored local environment file.

```powershell
Set-Location C:\GitHub\stockflow
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithExpiration
npm.cmd run dev --workspace=web
```

Open [StockFlow](http://127.0.0.1:5173). Keep Vite running while testing the native clients. The development proxy uses only loopback. There is no fallback to AWS.

In another PowerShell window, launch the [Windows desktop app](../../docs/runbooks/desktop.md).

```powershell
Set-Location C:\GitHub\stockflow
$env:STOCKFLOW_DESKTOP_ENV = 'local'
npm.cmd run dev:desktop
```

For [Android](../../docs/runbooks/mobile.md), connect one authorized USB device or start an emulator. The local debug variant has a separate application ID. The following assumes the default Windows SDK location.

```powershell
Set-Location C:\GitHub\stockflow
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb devices
npm.cmd run sync:mobile
if ($LASTEXITCODE) { throw 'Capacitor sync failed' }
.\apps\mobile\android\gradlew.bat -p apps/mobile/android :app:assembleLocal
if ($LASTEXITCODE) { throw 'Android build failed' }
& $adb reverse tcp:5173 tcp:5173
& $adb install -r .\apps\mobile\android\app\build\outputs\apk\local\app-local.apk
& $adb shell am start -n com.stockflow.mobile.local/com.stockflow.mobile.MainActivity
```

Remove the development tunnel after testing with `& $adb reverse --remove tcp:5173`. Only the local Android variant permits HTTP to 127.0.0.1. The WebView still loads packaged assets and uses the restricted native bridge.

## Sign in and manage batches

1. Choose **Create an account**. Enter a display name, email and matching passwords of 15–128 characters. Identity creates a new tenant and OWNER. Sign in with the same email and password.
2. Identity verifies the session via `GET /me`. Web keeps only the access token in the tab’s `sessionStorage` and verifies it with Identity after a reload. If storage is unavailable, the session stays in memory, as it does on Electron and Android. Sign-out, expiry or a protected 401 clears the session. A 403 or temporary failure during restoration offers a retry. There is no automatic renewal.
3. In **Products**, create an active product. Use **Stock Movements** for entries and withdrawals. In **Expiration**, choose **New batch**, search by product name or SKU, and enter a unique code and expiration date. Manufacturing date is optional and must be on or before expiration.
4. Use **Details** to inspect, edit or permanently close a batch. Filter by product or status. Closed records stay readable. The summary counts batches. Stock quantities change only through Inventory.
5. OWNER and MANAGER can update the warning window (1–365 days, initially 7). Save to reload server classifications. VIEWER can read. Only OWNER can write products.

## Build and verify

From the root, run `npm.cmd run test`, `npm.cmd run lint` and `npm.cmd run build`.
Turbo compiles the shared TypeScript sources through Web and reuses `apps/web/dist` for both native shells.
The integrated browser check covers sign-in, products, entries, withdrawals, low stock, batch classification and re-login.
Dashboard indicators reflect the records loaded. Low stock uses 10 units. The n8n notification workflow remains independent.
Use the existing promotion workflow for releases.

## Gateway contract for STF-41

Vite (development) and Caddy (integrated CI) use the same relative paths. Production Web uses the serving origin. Distributed native clients use the approved HTTPS QA origin. Existing QA lacks Identity and Expiration. Keep this build local until both services and routes are deployed and verified.

| Public path | Methods | Service path | Local port |
| --- | --- | --- | --- |
| `/api/identity/register`, `/api/identity/login` | POST, anonymous | `/api/v1/auth/register`, `/api/v1/auth/login` | 8083 |
| `/api/identity/me` | GET | `/api/v1/auth/me` | 8083 |
| `/api/expiration/batches` | GET, POST | `/api/v1/batches` | 8084 |
| `/api/expiration/batches/{id}` | GET, PUT | `/api/v1/batches/{id}` | 8084 |
| `/api/expiration/batches/{id}/close` | POST | `/api/v1/batches/{id}/close` | 8084 |
| `/api/expiration/summary` | GET | `/api/v1/expiration/summary` | 8084 |
| `/api/expiration/settings` | GET, PUT | `/api/v1/expiration/settings` | 8084 |
| `/api/catalog/*` | Existing | `/api/v1/*` | 18081 |
| `/api/inventory/*` | Existing | `/api/v1/inventory/*` | 18082 |

Preserve methods, query strings, JSON bodies, Bearer authorization on protected routes and response status codes. Disable API caching and credential logging. Configure compatible issuer, audience, scopes and signing material server-side only. Keep the existing HTTPS origin and do not add a stage prefix to the upstream paths.
