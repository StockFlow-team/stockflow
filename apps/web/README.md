# StockFlow shared client runbook

Web, Electron and Android use the same React bundle, types and API client. Use Node.js 24, npm 11.12.1, JDK 21 and Docker Desktop with Linux containers. Run `npm ci` once at the repository root after checkout.

## Local development

In PowerShell, start the eight services and the loopback gateway. For a fresh checkout, first follow the [Identity and Expiration image build instructions](../../docs/runbooks/expiration-management.md#start-locally) and the image builds in the READMEs of [Notification Delivery](../../services/notification-management/README.md#run-locally) and [Replenishment Planning](../../services/replenishment-management/README.md#run-locally). Keep the existing Compose volumes and ignored local environment file.

```powershell
Set-Location C:\GitHub\stockflow
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithExpiration -WithNotifications -WithReplenishment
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

## Follow low stock

A product has low stock when its quantity is at or below its threshold: its own rule or, without one, the default of the tenant. The screens compare both values themselves, so they are right immediately after a movement. If Monitoring does not answer, they use 10 units and **Stock bajo** says so.

| Page | Permission | Content |
| --- | --- | --- |
| **Alertas** | `alerts.read` | Alerts, newest first, with a status filter. `alerts.write` acknowledges open ones. The navigation shows how many are open. |
| **Reposición** | `replenishment.read` | Suggestions, starting with the pending ones. `replenishment.write` accepts or dismisses them. |
| **Configuración** | Any of `monitoring.read`, `notifications.read`, `replenishment.read` | Thresholds, email notifications and target stock. Each card needs its own permission, and is read-only without the `write` one. |

- Accepting a suggestion records the decision and never changes stock. **Preparar entrada** fills in the movement form, which the user still has to submit.
- While the page is visible, the open alert count and the list of **Alertas** or **Reposición** refresh every 15 seconds. The other pages change with **Actualizar**.
- Sign in again after upgrading Identity to obtain the new permissions. An older session keeps working without these pages.

## Build and verify

From the root, run `npm.cmd run test`, `npm.cmd run lint` and `npm.cmd run build`.
Turbo compiles the shared TypeScript sources through Web and reuses `apps/web/dist` for both native shells.
The integrated browser check covers sign-in, products, entries, withdrawals, batch classification and re-login. A second one follows low stock through its alert, email, suggestion and thresholds. With the stack and Vite running, install its dependencies once with `npm.cmd ci` in `tests/quality`, and run it there with the installed Chrome:

```powershell
$env:STOCKFLOW_BASE_URL = 'http://127.0.0.1:5173'
$env:STOCKFLOW_BROWSER = 'chrome'
npx.cmd playwright test stockflow.spec.ts --workers=1
```

The dashboard adds up all the inventory, up to 10,100 products, and counts at most the 100 most recent movements.
Use the existing promotion workflow for releases.

## Gateway contract

Vite (development) and Caddy (integrated CI) use the same relative paths. Production Web uses the serving origin. Distributed native clients use the approved HTTPS QA origin. The QA gateway serves these routes and the other operations of each service, and answers 404 to any other path. Above its limits of requests it answers 429: the clients show a message and keep the session.

| Public path | Methods | Service path | Local port |
| --- | --- | --- | --- |
| `/api/identity/register`, `/api/identity/login` | POST, anonymous | `/api/v1/auth/register`, `/api/v1/auth/login` | 8083 |
| `/api/identity/me` | GET | `/api/v1/auth/me` | 8083 |
| `/api/expiration/batches` | GET, POST | `/api/v1/batches` | 8084 |
| `/api/expiration/batches/{id}` | GET, PUT | `/api/v1/batches/{id}` | 8084 |
| `/api/expiration/batches/{id}/close` | POST | `/api/v1/batches/{id}/close` | 8084 |
| `/api/expiration/summary` | GET | `/api/v1/expiration/summary` | 8084 |
| `/api/expiration/settings` | GET, PUT | `/api/v1/expiration/settings` | 8084 |
| `/api/monitoring/settings` | GET, PUT | `/api/v1/monitoring/settings` | 8085 |
| `/api/monitoring/rules` | GET | `/api/v1/monitoring/rules` | 8085 |
| `/api/monitoring/rules/{productId}` | PUT, DELETE | `/api/v1/monitoring/rules/{productId}` | 8085 |
| `/api/alerts` | GET | `/api/v1/alerts` | 8086 |
| `/api/alerts/summary` | GET | `/api/v1/alerts/summary` | 8086 |
| `/api/alerts/{id}/acknowledge` | POST | `/api/v1/alerts/{id}/acknowledge` | 8086 |
| `/api/notifications` | GET | `/api/v1/notifications` | 8087 |
| `/api/notifications/settings` | GET, PUT | `/api/v1/notifications/settings` | 8087 |
| `/api/replenishment/settings` | GET, PUT | `/api/v1/replenishment/settings` | 8088 |
| `/api/replenishment/targets` | GET | `/api/v1/replenishment/targets` | 8088 |
| `/api/replenishment/targets/{productId}` | PUT, DELETE | `/api/v1/replenishment/targets/{productId}` | 8088 |
| `/api/replenishment/suggestions` | GET | `/api/v1/replenishment/suggestions` | 8088 |
| `/api/replenishment/suggestions/{id}/accept`, `/api/replenishment/suggestions/{id}/dismiss` | POST | The same path under `/api/v1/replenishment` | 8088 |
| `/api/catalog/*` | Existing | `/api/v1/*` | 18081 |
| `/api/inventory/*` | Existing | `/api/v1/inventory/*` | 18082 |

Call `/api/alerts` and `/api/notifications` without a trailing slash. Electron and Android accept only the operations in this table and the query strings that the client sends. A `DELETE` has no body and returns 204.

Preserve methods, query strings, JSON bodies, Bearer authorization on protected routes and response status codes. Disable API caching and credential logging. Configure compatible issuer, audience, scopes and signing material server-side only. Keep the existing HTTPS origin and do not add a stage prefix to the upstream paths.
