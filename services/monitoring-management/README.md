# Monitoring and Rules Service

| Metadata | Value |
| --- | --- |
| Project | StockFlow |
| Service ID | MS-05 |
| Service name | `monitoring-management` |
| Related Jira issue | STF-43 |
| HTTP port | 8085 |

## Purpose

Monitoring follows the stock of each product through the events of Inventory
Management, compares it with a threshold that the tenant manages, and announces
when a product enters or leaves low stock. Inventory remains the owner of stock.
MS-06 Alert Management and MS-08 Replenishment Planning consume the
announcements.

## Rules

- A product is in low stock when `quantity <= threshold`.
- The threshold of a product is its own rule or, without one, the tenant
  default. A tenant that never set a default uses 10.
- Thresholds are integers from 0 to 1,000,000,000.
- An event is published only when the state changes. A product starts as not
  low, so a low first quantity is announced.
- Changing the default reevaluates every known product without a rule. Saving or
  deleting a rule reevaluates its product.
- A repeated stock event, identified by `eventId`, has no effect.

## REST API

Base path: `/api/v1/monitoring`. The tenant always comes from the JWT.

| Method and path | Scope | Behavior |
| --- | --- | --- |
| `GET /settings` | `monitoring.read` | Returns the tenant default |
| `PUT /settings` | `monitoring.write` | Sets the tenant default |
| `GET /rules` | `monitoring.read` | Lists the product rules |
| `PUT /rules/{productId}` | `monitoring.write` | Creates or replaces a rule |
| `DELETE /rules/{productId}` | `monitoring.write` | Returns 204, also when no rule exists |
| `GET /products` | `monitoring.read` | Lists the known products and their state |

Both `PUT` operations take `{"lowStockThreshold": 10}`. Lists are ordered by
product ID and accept `limit` (1 to 100, default 50) and `offset` (0 to 10000).
`GET /products` also accepts `lowStock=true` or `lowStock=false`.

Every role can read. Only `OWNER` and `MANAGER` can write. Sign in again after
upgrading Identity to obtain the monitoring scopes.

Through the web gateway, the same operations are under `/api/monitoring`.

## Events

| Direction | Topic | Contract |
| --- | --- | --- |
| Consumes | `inventory.stock-changed.v1` | [Schema](../../contracts/events/inventory/stock-changed.v1.schema.json) |
| Publishes | `monitoring.threshold-reached.v1` | [Schema](../../contracts/events/monitoring/threshold-reached.v1.schema.json) |

[Event Contracts](../../contracts/events/README.md) describes keys, delivery and
versioning.

- Each stock event is processed in one database transaction, together with the
  event it may cause. The Kafka offset is committed afterwards.
- The last known name and SKU of each product are stored and included in the
  announcements. A stock event without them keeps the known values.
- Work of one tenant never overlaps, so a rule change and a stock event cannot
  overwrite each other.
- An invalid message is logged with its topic, partition and offset, and
  skipped. Any other failure is retried without limit, at most 10 seconds
  apart. Later events of the same consumer wait meanwhile.
- Events are published through a transactional outbox, as described in
  [ADR-006](../../docs/adr/ADR-006-event-publishing-transactional-outbox.md).

The service starts, stays healthy and answers requests without Kafka. It begins
to consume and publish by itself once Kafka is available.

## Configuration

| Variable | Purpose | Default |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` or `qa` | Required |
| `MONITORING_HTTP_HOST` | HTTP bind address | `127.0.0.1` |
| `MONITORING_HTTP_PORT` | HTTP port | `8085` |
| `MONITORING_JDBC_URL` | PostgreSQL URL | `jdbc:postgresql://127.0.0.1:5437/stockflow_monitoring` |
| `MONITORING_DB_USER` | Database user | `monitoring_dev` |
| `MONITORING_DB_PASSWORD` | Database password | Required |
| `STOCKFLOW_LOCAL_JWT_SECRET` | Local JWT signing secret | Required in `local` |
| `MONITORING_EVENTS_ENABLED` | Consumes and publishes events | `false` |
| `MONITORING_EVENTS_INTERVAL_MS` | Delay between publishing runs | `1000` |
| `MONITORING_CONSUMER_CHECK_INTERVAL_MS` | Delay between checks that the consumer runs | `5000` |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka address | `127.0.0.1:9092` |

The local Compose file enables events. The `qa` profile also requires the
database host, migration, TLS and JWT variables in `application-qa.yml` and
`JwtConfiguration`. See the [QA deployment](../../docs/runbooks/qa-deployment.md).

## Run locally

Requires JDK 21, Docker Desktop and PowerShell. From the repository root:

```powershell
foreach ($s in 'identity-management', 'monitoring-management') {
    & ".\services\$s\gradlew.bat" -p ".\services\$s" bootJar
    docker build -f "services/$s/Dockerfile" -t "stockflow/${s}:0.1.0-local" .
}
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithMonitoring
python tests/quality/monitoring.py --isolated
```

The other service images must already exist. Add `-WithExpiration` to include
Expiration. Then open [Swagger](http://127.0.0.1:8085/swagger-ui/index.html) or
[health](http://127.0.0.1:8085/actuator/health).

Run the tests from `services/monitoring-management`. They need Docker:

```powershell
.\gradlew.bat clean test bootJar
```

## Limits

- A product becomes known with its first stock event. Stock registered before
  STF-42 appears only after the next movement of the product.
- The service does not check that a product exists in Product Catalog. A rule
  can be saved for any product ID, and an inactive product is still monitored.
- Low stock is the only condition.
- Processed event IDs and published outbox rows are not removed yet.
