# Notification Delivery Service

| Metadata | Value |
| --- | --- |
| Project | StockFlow |
| Service ID | MS-07 |
| Service name | `notification-management` |
| Related Jira issue | STF-45 |
| HTTP port | 8087 |

## Purpose

Notification Delivery emails a tenant when Alert Management opens an alert, and
records the result of every request. Each tenant chooses one recipient.

## Rules

- A tenant has one recipient and an enabled flag. Without an enabled recipient,
  its requests are `SKIPPED`. Changing the settings later does not send them.
- Each request has one delivery, identified by the `messageId` of the request.
- A request gets at most 5 attempts, with waits of 2, 5, 10 and 20 seconds. Each
  attempt uses the settings of that moment.
- A repeated message never sends a second email. If its delivery is `FAILED`, it
  gets a new round of attempts.

| Status | Meaning |
| --- | --- |
| `PENDING` | Attempts are in progress |
| `SENT` | The SMTP server accepted the email |
| `FAILED` | The attempts are exhausted |
| `SKIPPED` | The tenant had no recipient or had notifications disabled |

## REST API

Base path: `/api/v1/notifications`. The tenant always comes from the JWT.

| Method and path | Scope | Behavior |
| --- | --- | --- |
| `GET /settings` | `notifications.read` | Returns the settings |
| `PUT /settings` | `notifications.write` | Replaces the recipient and the enabled flag |
| `GET /` | `notifications.read` | Lists deliveries, newest first |
| `GET /{id}` | `notifications.read` | Returns a delivery, or 404 |

`PUT /settings` takes `{"recipientEmail": "warehouse@example.com", "enabled": true}`.
The recipient is one ASCII address of at most 254 characters. It can be `null`
only when `enabled` is `false`.

Call the list without a trailing slash. It accepts `status`, `limit` (1 to 100,
default 50) and `offset` (0 to 10000).

The `id` of a delivery is its `messageId`. `recipientEmail` and `lastError`
belong to the latest attempt that had them, so a `SENT` delivery can show the
error of an earlier attempt.

Every role can read. Only `OWNER` and `MANAGER` can write. Sign in again after
upgrading Identity to obtain the notification scopes.

Through the web gateway, the same operations are under `/api/notifications`.

## Messages

The service consumes the RabbitMQ queue `notifications.send`
([schema](../../contracts/messages/notifications/send.v1.schema.json)).
[Message Contracts](../../contracts/messages/README.md) describes the queues,
their arguments, delivery and versioning.

- Messages are processed one at a time and acknowledged after their result is
  committed.
- The attempt count and the time of the next attempt are stored, so a restarted
  service continues where it stopped. No transaction is open during the waits.
- The delivery stays locked while its email is sent. Two copies of a message
  share the same attempts, even in different instances.
- When the attempts are exhausted, the message goes to `notifications.dead`.
- An invalid message goes there directly, without a delivery. The log has the
  reason and never the payload. A product name or SKU that is missing or too
  long does not make a message invalid.
- A database failure uses no attempt. The message returns to its queue after 5
  seconds.

The service starts, stays healthy and answers requests without RabbitMQ and the
SMTP server. It begins to consume by itself once RabbitMQ is available.

### Send a failed message again

Fix the cause first. In the
[RabbitMQ management page](http://127.0.0.1:15672), open the queue
`notifications.dead` and get the message with an acknowledgement mode that does
not requeue it. Then publish the same payload to the queue `notifications.send`.
Do not return invalid messages: they are rejected again.

## Email

Emails are plain UTF-8 text with the product name, SKU, quantity, threshold and
detection time in UTC. The product ID replaces an unknown name. Line breaks and
other control characters in a name or SKU become spaces.

The `Message-ID` header is derived from `messageId`, so every copy of an email
has the same one. Stored errors contain the kind of failure and the SMTP reply
code only, because servers repeat addresses in their answers.

## Configuration

| Variable | Purpose | Default |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` or `qa` | Required |
| `NOTIFICATION_HTTP_HOST` | HTTP bind address | `127.0.0.1` |
| `NOTIFICATION_HTTP_PORT` | HTTP port | `8087` |
| `NOTIFICATION_JDBC_URL` | PostgreSQL URL | `jdbc:postgresql://127.0.0.1:5439/stockflow_notification` |
| `NOTIFICATION_DB_USER` | Database user | `notification_dev` |
| `NOTIFICATION_DB_PASSWORD` | Database password | Required |
| `STOCKFLOW_LOCAL_JWT_SECRET` | Local JWT signing secret | Required in `local` |
| `NOTIFICATION_EVENTS_ENABLED` | Consumes notification requests | `false` |
| `NOTIFICATION_RETRY_DELAYS` | Waits between attempts. There is one more attempt than waits | `2s,5s,10s,20s` |
| `NOTIFICATION_REQUEUE_DELAY` | Wait before a message returns to its queue after a database failure | `5s` |
| `NOTIFICATION_SMTP_HOST`, `NOTIFICATION_SMTP_PORT` | SMTP server | `127.0.0.1`, `1025` |
| `NOTIFICATION_SMTP_USER`, `NOTIFICATION_SMTP_PASSWORD` | SMTP credentials | None |
| `NOTIFICATION_SMTP_STARTTLS` | Requires an encrypted SMTP connection | `false` |
| `NOTIFICATION_EMAIL_SENDER` | Sender address | `notifications@stockflow.local` |
| `RABBITMQ_HOST`, `RABBITMQ_PORT` | RabbitMQ address | `127.0.0.1`, `5672` |
| `RABBITMQ_USER` | RabbitMQ user | `stockflow` |
| `RABBITMQ_PASSWORD` | RabbitMQ password | Required when events are enabled |

SMTP connections, reads and writes time out after 5 seconds each.

The local Compose file enables events and uses Mailpit. The `qa` profile always
requires STARTTLS and has no default for the SMTP host and the sender. It also
requires the database host, migration, TLS and JWT variables in
`application-qa.yml` and `JwtConfiguration`. See the [QA deployment](../../docs/runbooks/qa-deployment.md).

## Run locally

Requires JDK 21, Docker Desktop and PowerShell. From the repository root:

```powershell
foreach ($s in 'identity-management', 'inventory-management', 'monitoring-management',
        'alert-management', 'notification-management') {
    & ".\services\$s\gradlew.bat" -p ".\services\$s" bootJar
    docker build -f "services/$s/Dockerfile" -t "stockflow/${s}:0.1.0-local" .
}
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithNotifications
python tests/quality/notifications.py --isolated
```

The Product Catalog image must already exist. `-WithNotifications` includes
Alerts, Monitoring and Mailpit. Then open
[Swagger](http://127.0.0.1:8087/swagger-ui/index.html),
[health](http://127.0.0.1:8087/actuator/health) or the
[received emails](http://127.0.0.1:18025).

Run the tests from `services/notification-management`. They need Docker:

```powershell
.\gradlew.bat clean test bootJar
```

## Limits

- An SMTP server cannot join a database transaction. If the service stops after
  the server accepts an email and before `SENT` is committed, or if the answer
  of the server is lost, a second email is sent. It has the same `Message-ID`.
- An attempt that the service did not finish because it stopped is not counted.
- `SENT` means that the SMTP server accepted the email. Later bounces are not
  known.
- While one message waits for its next attempt, the messages behind it wait too.
  More instances can process them in parallel.
- If someone deletes a queue while the service is connected, it is declared again
  on the next connection, which also happens when the service restarts.
- Nothing watches `notifications.dead`.
- Deliveries are not removed yet.
