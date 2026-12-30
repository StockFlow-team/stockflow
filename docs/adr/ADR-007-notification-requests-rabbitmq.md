# ADR-007: Request Notifications through RabbitMQ

| Property | Value |
|---|---|
| Status | Accepted |
| Date | 2026-12-29 |
| Related issue | STF-44 |
| Decision scope | Asynchronous microservice communication |

## 1. Context

Alert Management opens an alert when a product enters low
stock, and the tenant must be notified once.

MS-07 Notification Delivery will send the notifications.
Sending can fail or take long, and must not delay or
prevent an alert.

StockFlow already publishes domain events on Apache Kafka,
as described in ADR-006.

## 2. Decision

Alert Management requests each notification with a message
to the RabbitMQ queue `notifications.send`.

Each broker has one role:

- Kafka carries facts. Several services can read the same
  event, each at its own pace, and replay it.
- RabbitMQ carries tasks. One worker takes each message,
  acknowledges it when done, and can retry it or reject it
  to a dead-letter queue.

The request is stored in `outbox_messages` in the same
transaction as the alert. A scheduled publisher sends the
pending rows in order, as in ADR-006.

A row is published only after RabbitMQ confirms a
persistent message that reached a queue.

Rejected messages go to `notifications.dead`.

Message contracts are JSON Schema files under
`contracts/messages`.

## 3. Considered Alternatives

### 3.1. A Kafka Topic

Advantages:

- No additional broker.

Disadvantages:

- A message that fails blocks the ones behind it in its
  partition, unless the worker implements its own retry
  and dead-letter topics.
- The number of partitions limits the number of workers.

### 3.2. A Synchronous Call to Notification Delivery

Advantages:

- No broker between both services.

Disadvantages:

- Alerts would depend on the availability and speed of
  Notification Delivery.

### 3.3. RabbitMQ with a Transactional Outbox

Advantages:

- Acknowledgement, redelivery and dead-lettering of
  single messages are part of the broker.
- Alerts continue while the broker is unavailable.

Disadvantages:

- A second broker to operate.
- The worker can receive duplicates.

This alternative is selected.

## 4. Configuration Decision

The initial policy uses:

- A publishing interval of 1000 milliseconds.
- A maximum of 50 messages per run.
- A maximum wait of 5 seconds for each confirmation.
- Durable queues and persistent messages.

These values are initial engineering defaults
and require subsequent performance evaluation.

## 5. Consistency Strategy

Delivery is at least once. A message whose confirmation is
lost is sent again with the same `messageId`, so
Notification Delivery must deduplicate by `messageId`.

## 6. Consequences

### Positive Consequences

- Each new alert has exactly one notification request.
- Broker failures do not affect alerts or the REST API.
- Notification Delivery can add workers without
  changes in Alert Management.

### Trade-offs

- Local and future environments run two brokers.
- One message that the broker always refuses would block
  the ones behind it until it is resolved.
- Both services must declare the queues with the
  same arguments.

## 7. Validation

The implementation is supported by:

- Integration tests with real PostgreSQL, Kafka and
  RabbitMQ containers.
- Tests of a stopped broker, a missing queue, a missing
  confirmation, and rollback.
- Architecture boundary tests.

## 8. Follow-Up

MS-07 implements the worker and its retry policy since
STF-45. Its README describes them.

Deferred work includes:

- Monitoring of `notifications.dead`. An operator can
  return its messages by hand.
- Clean-up of sent outbox rows.
- A RabbitMQ broker in the QA environment.
