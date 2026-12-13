# Expiration Management (STF-39)

Expiration tracks product batches, dates and warning thresholds per tenant. Its summary counts batches. Inventory owns all stock balances and movements. Batch quantities and stock deductions are outside this service's scope.

## Start locally

Use JDK 21, PowerShell and Docker Desktop with Linux containers. Build Identity and Expiration on first use or after changing their code. For subsequent starts, run the last command from the repository root.

```powershell
Set-Location C:\GitHub\stockflow
foreach ($service in 'identity-management', 'expiration-management') {
    $dir = ".\services\$service"
    & "$dir\gradlew.bat" -p $dir bootJar
    if ($LASTEXITCODE) { throw "Gradle failed for $service" }
    docker build -f "$dir\Dockerfile" -t "stockflow/${service}:0.1.0-local" .
    if ($LASTEXITCODE) { throw "Docker failed for $service" }
}
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithExpiration
```

The `stockflow-stf38` stack exposes Catalog (18081, gRPC 19091), Inventory (18082), Identity (8083) and Expiration (8084) on loopback. Check [Expiration health](http://127.0.0.1:8084/actuator/health) without authentication.

Compose connects Expiration to `expiration-db:5432/stockflow_expiration` on a dedicated network. PostgreSQL is available locally on port 5436. Flyway creates `product_batches` and `expiration_settings` in this database. Keep the named volume and ignored `infrastructure/docker/.env.identity-local` file together. The helper generates missing local credentials for Expiration without rotating existing ones.

## Register and inspect a batch

1. In [Identity Swagger](http://127.0.0.1:8083/swagger-ui/index.html), register if needed and use `POST /api/v1/auth/login`. Sign in again after upgrading to obtain the expiration scopes.
2. In [Catalog Swagger](http://127.0.0.1:18081/swagger-ui/index.html), select **Authorize** and paste only the `accessToken` value in a private browser session. Create a product as OWNER or select an existing active product for your tenant.
3. Authorize in [Expiration Swagger](http://127.0.0.1:8084/swagger-ui/index.html) with the same token. Call `POST /api/v1/batches` with the actual product UUID and a fresh batch code. Never save tokens in examples or logs.

```json
{
  "productId": "117fb6b2-8925-4ad8-803a-69d20e38705e",
  "batchCode": "lot-001",
  "manufacturedOn": "2026-11-01",
  "expiresOn": "2026-12-20"
}
```

Expect HTTP 201 and `LOT-001`. Codes have up to 64 characters. The service trims surrounding whitespace and uppercases with `Locale.ROOT`. Use ASCII letters or digits first, then letters, digits, dots, underscores or hyphens. Codes stay unique per tenant and product even after closure. ISO dates may be in the past. Optional `manufacturedOn` must be on or before `expiresOn`.

All paths below use `/api/v1`. The JWT supplies `tenant_id`. OWNER and MANAGER have `expiration.read` and `expiration.write`. VIEWER has `expiration.read` only. Registration also requires `catalog.read`.

- Read with `GET /batches` or `GET /batches/{id}`. Filter by `productId` and `status`. Results sort by expiration date then UUID. Use `limit` 1–100 (default 50) and `offset` 0–10000 (default 0).
- Replace code and dates with `PUT /batches/{id}`. Omit `productId` and `tenantId`. Omitting `manufacturedOn` clears it. `POST /batches/{id}/close` is idempotent. Closed batches remain readable and reject edits. There is no delete endpoint.
- Read `GET /expiration/settings` or send `{"warningDays":14}` to `PUT /expiration/settings`. The tenant default is 7 days and the valid range is 1–365. Changes affect classification immediately and preserve dates.
- `GET /expiration/summary` returns counts, `asOf` and `warningDays`. Try three different codes expiring yesterday, on `asOf + warningDays` and one day later. Expect EXPIRED, EXPIRING_SOON and VALID respectively.

## Status and integration limits

Each request uses one date in `EXPIRATION_TIME_ZONE` (default `America/Guayaquil`). CLOSED takes precedence. Open batches are EXPIRED before today, EXPIRES_TODAY today, EXPIRING_SOON from tomorrow through the warning limit inclusive, and VALID afterwards. Classification runs on demand. All tenants share a time zone and there are no scheduled notifications.

Registration forwards the authenticated JWT to Catalog's `ValidateProduct` gRPC method. An inaccessible product returns 404 and an inactive product returns 409. A timeout (default 2 seconds), unavailable Catalog or open circuit returns 503 without inserting a batch. Historical reads remain available if a product becomes inactive or Catalog goes offline.

Local gRPC uses plaintext on the isolated development network. The QA profile verifies the Catalog certificate and hostname and requires TLS for REST and PostgreSQL. For STF-40 and STF-41, review deployment secrets, database grants, certificates and HTTPS routing, then connect client sign-in, token expiry and role-aware batch screens. This setup only starts local services.
