# Identity Management · Local development

Identity registers users in new tenants, verifies passwords and issues access
tokens. Catalog and Inventory validate each token locally. Keep all three
services on the same local signing secret.

## Start the isolated stack

Use JDK 21, Docker Desktop with Linux containers and PowerShell. Run from the
repository root. Gradle builds the JAR before Docker packages it.

```powershell
Set-Location C:\GitHub\stockflow
.\services\identity-management\gradlew.bat -p services/identity-management bootJar
if ($LASTEXITCODE) { throw 'Identity build failed' }
docker build -f services/identity-management/Dockerfile -t stockflow/identity-management:0.1.0-local .
if ($LASTEXITCODE) { throw 'Identity image build failed' }
.\services\identity-management\scripts\Start-LocalStack.ps1
```

The helper uses project `stockflow-stf38`, reuses local Catalog and Inventory
images when available and creates `infrastructure/docker/.env.identity-local`
once with random local secrets. Keep that ignored file private and retain it
with the volumes. Rerun the last command to start the stack again.

| Service | Loopback HTTP | PostgreSQL host port |
| --- | --- | --- |
| Identity | 8083 | 5435 |
| Catalog | 18081 | 15433 |
| Inventory | 18082 | 15434 |

The standard Compose overlays default to Catalog 8081 and Inventory 8082.
Identity uses `SPRING_PROFILES_ACTIVE=local`, `IDENTITY_DB_USER`,
`IDENTITY_DB_PASSWORD`, `IDENTITY_JDBC_URL` and `STOCKFLOW_LOCAL_JWT_SECRET`
(at least 32 random bytes). Flyway migrates `stockflow_identity` on startup.
`IDENTITY_TOKEN_MINUTES` accepts 1–60 and defaults to 60.

## Register and sign in

Open [Swagger UI](http://127.0.0.1:8083/swagger-ui/index.html) or run the
following in PowerShell. Use a disposable local email and a password of 15–128
characters. Skip the registration line for an existing account.

```powershell
$auth = 'http://127.0.0.1:8083/api/v1/auth'
$credential = Get-Credential -Message 'Local email and password'
$login = @{ email = $credential.UserName; password = $credential.GetNetworkCredential().Password }
try {
    $registration = $login + @{ displayName = 'Local demo' }
    $profile = Invoke-RestMethod -Method Post -Uri "$auth/register" -ContentType 'application/json' -Body ($registration | ConvertTo-Json)
    $session = Invoke-RestMethod -Method Post -Uri "$auth/login" -ContentType 'application/json' -Body ($login | ConvertTo-Json)
    $headers = @{ Authorization = "Bearer $($session.accessToken)" }
    Invoke-RestMethod -Uri "$auth/me" -Headers $headers
    Invoke-RestMethod -Uri 'http://127.0.0.1:18081/api/v1/products' -Headers $headers
    Invoke-RestMethod -Uri 'http://127.0.0.1:18082/api/v1/inventory/items' -Headers $headers
} finally {
    Remove-Variable credential,login,registration,session,headers -ErrorAction SilentlyContinue
}
```

Check `GET /actuator/health` without credentials. For a disposable two-tenant
demonstration, `python tests/quality/identity.py --isolated` creates synthetic
records in the isolated databases and leaves them in place.

## Boundaries

- Each registration receives OWNER on a fresh tenant. MANAGER can read the
  catalog and manage inventory. VIEWER can read both. One active membership
  is allowed per user. Account administration and invitations are out of scope.
- Per minute, each instance admits 30 combined registration/login attempts
  per source IP and five login attempts per normalized email, including
  successful attempts. The 4,096-entry in-memory limiter resets on restart.
  Review proxy addresses and shared rate limiting before scaling out.
- HS256 uses issuer and audience `stockflow-local`, UUID `sub` and `tenant_id`,
  and a space-separated `scope`. Every verifier holds signing capability.
  Plan asymmetric signing with public verification keys and rotation before
  expanding that trust boundary. Existing bearer tokens can remain valid in
  downstream services until expiry even after membership changes.
- STF-40 and STF-41 integration needs reviewed environment-specific secrets,
  HTTPS routing and client sign-in, in-memory session handling and expiry
  behavior. This service is configured for local use only.
