# Replenishment Planning Service

| Metadata | Value |
| --- | --- |
| Project | StockFlow |
| Service ID | MS-08 |
| Service name | `replenishment-management` |
| Related Jira issue | STF-49 |
| HTTP port | 8088 |

## Purpose

Replenishment Planning suggests how many units to restock when a product enters
low stock, and records what the user decides. It never changes stock and calls
no other service.

## Rules

- The target stock is the quantity that a product should have after restocking,
  from 1 to 1,000,000,000.
- A product uses its own target or, without one, the tenant default. A tenant
  that never set a default uses 20.
- The effective target is at least `threshold + 1`. A lower one would leave the
  product in low stock.
- Suggested units = `max(1, effective target - current quantity)`.
- Each low-stock period of a product gets one suggestion. After the user decides,
  no other one opens until the product leaves low stock and enters it again.

| Status | Meaning |
| --- | --- |
| `PENDING` | Waits for the user. It follows the stock and the target |
| `ACCEPTED` | The user accepted it. Its values no longer change |
| `DISMISSED` | The user dismissed it. Its values no longer change |
| `CLOSED` | The product left low stock before the user decided |

Only a `PENDING` suggestion can change.

## REST API

Base path: `/api/v1/replenishment`. The tenant always comes from the JWT.

| Method and path | Scope | Behavior |
| --- | --- | --- |
| `GET /settings` | `replenishment.read` | Returns the tenant default |
| `PUT /settings` | `replenishment.write` | Sets the tenant default |
| `GET /targets` | `replenishment.read` | Lists the product targets |
| `PUT /targets/{productId}` | `replenishment.write` | Creates or replaces a product target |
| `DELETE /targets/{productId}` | `replenishment.write` | Returns 204, also when no target exists |
| `GET /suggestions` | `replenishment.read` | Lists suggestions, newest first |
| `GET /suggestions/{id}` | `replenishment.read` | Returns a suggestion, or 404 |
| `POST /suggestions/{id}/accept` | `replenishment.write` | Returns the suggestion, 404, or 409 if it is dismissed or closed |
| `POST /suggestions/{id}/dismiss` | `replenishment.write` | Returns the suggestion, 404, or 409 if it is accepted or closed |

Both `PUT` operations take `{"targetStock": 20}`. Lists accept `limit` (1 to 100,
default 50) and `offset` (0 to 10000). Targets are ordered by product ID.
`GET /suggestions` also accepts `status` and `productId`.

In a suggestion, `targetStock` is the effective target. Repeating a decision
returns the same result, with the user and time of the first one.

Every role can read. Only `OWNER` and `MANAGER` can write. Sign in again after
upgrading Identity to obtain the replenishment scopes.

Through the web gateway, the same operations are under `/api/replenishment`.

## Events

The service consumes two topics and publishes none.

| Topic | What it gives | Contract |
| --- | --- | --- |
| `inventory.stock-changed.v1` | Quantity, product name and SKU | [Schema](../../contracts/events/inventory/stock-changed.v1.schema.json) |
| `monitoring.threshold-reached.v1` | Low-stock state and threshold | [Schema](../../contracts/events/monitoring/threshold-reached.v1.schema.json) |

[Event Contracts](../../contracts/events/README.md) describes keys, delivery and
versioning.

- There is no order between the topics, and the final result does not depend on
  it. If the known quantity is still above the threshold of a `REACHED` event, the
  service waits for the event that explains it.
- The quantity, name and SKU of a threshold event are used only while they are
  unknown. An event without a name or SKU keeps the known ones.
- Each event is processed in one database transaction. The Kafka offset is
  committed afterwards. A repeated event, identified by `eventId`, has no effect.
- Work of one tenant never overlaps, so an event and a decision cannot overwrite
  each other.
- An invalid message is logged with its topic, partition and offset, and
  skipped. Any other failure is retried without limit, at most 10 seconds
  apart. Later events of both topics wait meanwhile.

The service starts, stays healthy and answers requests without Kafka. It begins
to consume by itself once Kafka is available.

## Configuration

| Variable | Purpose | Default |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` or `qa` | Required |
| `REPLENISHMENT_HTTP_HOST` | HTTP bind address | `127.0.0.1` |
| `REPLENISHMENT_HTTP_PORT` | HTTP port | `8088` |
| `REPLENISHMENT_JDBC_URL` | PostgreSQL URL | `jdbc:postgresql://127.0.0.1:5440/stockflow_replenishment` |
| `REPLENISHMENT_DB_USER` | Database user | `replenishment_dev` |
| `REPLENISHMENT_DB_PASSWORD` | Database password | Required |
| `STOCKFLOW_LOCAL_JWT_SECRET` | Local JWT signing secret | Required in `local` |
| `REPLENISHMENT_EVENTS_ENABLED` | Consumes events | `false` |
| `REPLENISHMENT_CONSUMER_CHECK_INTERVAL_MS` | Delay between checks that the consumer runs | `5000` |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka address | `127.0.0.1:9092` |

The local Compose file enables events. The `qa` profile also requires the
database host, migration, TLS and JWT variables in `application-qa.yml` and
`JwtConfiguration`. See the [QA deployment](../../docs/runbooks/qa-deployment.md).

## Run locally

Requires JDK 21, Docker Desktop and PowerShell. From the repository root:

```powershell
foreach ($s in 'identity-management', 'replenishment-management') {
    & ".\services\$s\gradlew.bat" -p ".\services\$s" bootJar
    docker build -f "services/$s/Dockerfile" -t "stockflow/${s}:0.1.0-local" .
}
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithReplenishment
python tests/quality/replenishment.py --isolated
```

The other service images must already exist. `-WithReplenishment` includes
Monitoring, and can be combined with `-WithNotifications`. Then open
[Swagger](http://127.0.0.1:8088/swagger-ui/index.html) or
[health](http://127.0.0.1:8088/actuator/health).

Run the tests from `services/replenishment-management`. They need Docker:

```powershell
.\gradlew.bat clean test bootJar
```

## Limits

- Monitoring announces a threshold only when the low-stock state changes. If a
  threshold changes while its product stays in low stock, suggestions keep using
  the announced one.
- On its first start, the service reads the events that Kafka still retains. It
  knows nothing about older ones.
- The service does not check that a product exists in Product Catalog. A target
  can be saved for any product ID.
- An inactive product still gets suggestions, although it cannot receive stock.
- Suggestions and processed event IDs are not removed yet.
