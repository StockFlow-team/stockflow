# Alert Management Service

| Metadata | Value |
| --- | --- |
| Project | StockFlow |
| Service ID | MS-06 |
| Service name | `alert-management` |
| Related Jira issue | STF-44 |
| HTTP port | 8086 |

## Purpose

Alert Management turns the threshold events of Monitoring into alerts that
users can follow. It keeps one alert for each low-stock episode until the stock
recovers, and requests one notification when the alert opens. MS-07
[Notification Delivery](../notification-management/README.md) sends the
notifications.

## Rules

- An alert is `OPEN`, `ACKNOWLEDGED` or `RESOLVED`. The first two are active.
- A tenant has at most one active alert per product and condition.
- A `REACHED` event opens an alert if none is active. A `CLEARED` event resolves
  the active one, whether it was acknowledged or not. Otherwise nothing changes.
- A new episode opens a new alert. Resolved alerts stay as history.
- Users acknowledge open alerts. Repeating it changes nothing, and a resolved
  alert cannot be acknowledged.
- Users cannot resolve alerts. Only the recovery of stock, or a threshold change
  with the same effect, does.
- Opening an alert requests one notification. Acknowledging and resolving
  request none.
- A repeated threshold event, identified by `eventId`, has no effect.

## REST API

Base path: `/api/v1/alerts`. The tenant always comes from the JWT.

| Method and path | Scope | Behavior |
| --- | --- | --- |
| `GET /` | `alerts.read` | Lists alerts, newest first |
| `GET /summary` | `alerts.read` | Counts alerts by status |
| `GET /{id}` | `alerts.read` | Returns an alert, or 404 |
| `POST /{id}/acknowledge` | `alerts.write` | Returns the alert, 404, or 409 if it is resolved |

Call the list without a trailing slash. It accepts `status`, `productId`,
`limit` (1 to 100, default 50) and `offset` (0 to 10000).

`quantity` and `threshold` are those of the detection. `openedAt` and
`resolvedAt` are the times that Monitoring reported. `acknowledgedBy` is the user
ID from the JWT.

Every role can read. Only `OWNER` and `MANAGER` can write. Sign in again after
upgrading Identity to obtain the alert scopes.

Through the web gateway, the same operations are under `/api/alerts`.

## Events and messages

| Direction | Broker | Topic or queue | Contract |
| --- | --- | --- | --- |
| Consumes | Kafka | `monitoring.threshold-reached.v1` | [Schema](../../contracts/events/monitoring/threshold-reached.v1.schema.json) |
| Sends | RabbitMQ | `notifications.send` | [Schema](../../contracts/messages/notifications/send.v1.schema.json) |

[Message Contracts](../../contracts/messages/README.md) describes the queues,
their arguments, delivery and versioning.
[ADR-007](../../docs/adr/ADR-007-notification-requests-rabbitmq.md) explains why
notifications use RabbitMQ.

- Each threshold event is processed in one database transaction, together with
  the notification request it may cause. The Kafka offset is committed
  afterwards.
- A request includes the product name and SKU of its threshold event, if any.
  Alerts do not store them.
- Work of one tenant never overlaps, so an acknowledgement and a recovery cannot
  overwrite each other.
- An invalid message is logged with its topic, partition and offset, and
  skipped. Any other failure is retried without limit, at most 10 seconds
  apart. Later events of the same consumer wait meanwhile.
- Requests wait in `outbox_messages` and are sent in order. A request counts as
  sent only when RabbitMQ confirms it in a queue. The first failure ends the run,
  and the next run tries again.

The service starts, stays healthy and answers requests without Kafka and
RabbitMQ. It begins to consume and send by itself once they are available.

## Configuration

| Variable | Purpose | Default |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` or `qa` | Required |
| `ALERT_HTTP_HOST` | HTTP bind address | `127.0.0.1` |
| `ALERT_HTTP_PORT` | HTTP port | `8086` |
| `ALERT_JDBC_URL` | PostgreSQL URL | `jdbc:postgresql://127.0.0.1:5438/stockflow_alert` |
| `ALERT_DB_USER` | Database user | `alert_dev` |
| `ALERT_DB_PASSWORD` | Database password | Required |
| `STOCKFLOW_LOCAL_JWT_SECRET` | Local JWT signing secret | Required in `local` |
| `ALERT_EVENTS_ENABLED` | Consumes events and sends notification requests | `false` |
| `ALERT_EVENTS_INTERVAL_MS` | Delay between sending runs | `1000` |
| `ALERT_CONSUMER_CHECK_INTERVAL_MS` | Delay between checks that the consumer runs | `5000` |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka address | `127.0.0.1:9092` |
| `RABBITMQ_HOST`, `RABBITMQ_PORT` | RabbitMQ address | `127.0.0.1`, `5672` |
| `RABBITMQ_USER` | RabbitMQ user | `stockflow` |
| `RABBITMQ_PASSWORD` | RabbitMQ password | Required when events are enabled |

The local Compose file enables events. The `qa` profile also requires the
database host, migration, TLS and JWT variables in `application-qa.yml` and
`JwtConfiguration`. See the [QA deployment](../../docs/runbooks/qa-deployment.md).

## Run locally

Requires JDK 21, Docker Desktop and PowerShell. From the repository root:

```powershell
foreach ($s in 'identity-management', 'alert-management') {
    & ".\services\$s\gradlew.bat" -p ".\services\$s" bootJar
    docker build -f "services/$s/Dockerfile" -t "stockflow/${s}:0.1.0-local" .
}
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithAlerts
python tests/quality/alerts.py --isolated
```

The other service images must already exist. `-WithAlerts` includes Monitoring.
Then open [Swagger](http://127.0.0.1:8086/swagger-ui/index.html),
[health](http://127.0.0.1:8086/actuator/health) or the
[RabbitMQ management page](http://127.0.0.1:15672). Its user is `stockflow`, and
the script stores the generated password in
`infrastructure/docker/.env.identity-local`.

Run the tests from `services/alert-management`. They need Docker:

```powershell
.\gradlew.bat clean test bootJar
```

## Limits

- Without Notification Delivery, nothing reads `notifications.send`, so its
  messages stay in the queue.
- If someone deletes a queue while the service is connected, requests wait until
  the queue is declared again, which also happens when the service restarts.
- Low stock is the only condition.
- Alerts, processed event IDs and sent outbox rows are not removed yet.
