# ADR-006: Publish Domain Events with a Transactional Outbox and Apache Kafka

| Property | Value |
|---|---|
| Status | Accepted |
| Date | 2026-12-29 |
| Related issue | STF-42 |
| Decision scope | Asynchronous microservice communication |

## 1. Context

Inventory Management commits stock movements that other
services need to know about. MS-05 Monitoring and Rules
will be the first consumer.

Before this decision, no service published events.

PostgreSQL and a message broker cannot commit together.
Publishing after the commit can lose an event if the
service stops in between. Publishing before the commit
can announce a movement that is later rolled back.

Registering movements must not depend on the
availability of a broker.

## 2. Decision

StockFlow publishes domain events through a
transactional outbox and Apache Kafka.

Inventory Management inserts one row into `outbox_events`
in the same transaction as the stock movement.

A scheduled publisher reads pending rows in order, sends
them one at a time, and marks each row as published after
the broker acknowledges it.

The publisher stops at the first failure and tries the
same row again in its next run. It never skips a row.

A PostgreSQL advisory lock allows only one instance
to publish at a time.

Movements are announced on `inventory.stock-changed.v1`.
The message key is `tenantId:productId`, so the events of
one product stay in order.

The outbox and the publisher belong to the outbound
adapters. The domain and application layers remain
independent of Kafka.

Publishing is disabled by default and enabled through
`INVENTORY_EVENTS_ENABLED`. Outbox rows are written
in both cases.

Event contracts are JSON Schema files under
`contracts/events`.

## 3. Considered Alternatives

### 3.1. Publish Directly after the Commit

Send the event to the broker once the movement is stored.

Advantages:

- No additional table or scheduled process.

Disadvantages:

- Events are lost if the service or the broker fails
  between the commit and the send.
- Lost events leave no trace to recover from.

### 3.2. Synchronous Calls to Consumers

Notify each interested service through gRPC or REST.

Advantages:

- Reuses the existing communication mechanisms.

Disadvantages:

- Inventory must know every consumer.
- An unavailable consumer affects stock movements
  or misses the change.

### 3.3. Change Data Capture

Read the PostgreSQL log with a tool such as Debezium.

Advantages:

- No polling and lower publishing latency.

Disadvantages:

- Requires an additional platform to operate.
- Not justified by the current event volume.

### 3.4. Transactional Outbox with Kafka

Store the event with the movement and publish it later.

Advantages:

- An event exists if and only if its movement was committed.
- Movements continue while the broker is unavailable.
- Kafka keeps order within a key, retains messages, and
  lets each consumer read at its own pace.

Disadvantages:

- Consumers can receive duplicates.
- Publishing adds a short delay.
- The outbox table grows with each movement.

This alternative is selected.

## 4. Configuration Decision

The initial policy uses:

- A publishing interval of 1000 milliseconds.
- A maximum of 50 events per run.
- Acknowledgement from all in-sync replicas.
- An idempotent producer.
- A maximum blocking time of 3000 milliseconds.
- A request timeout of 3000 milliseconds.
- A delivery timeout of 5000 milliseconds.

These values are initial engineering defaults
and require subsequent performance evaluation.

## 5. Consistency Strategy

Delivery is at least once.

If the service stops after an acknowledgement and before
its transaction commits, the event is sent again with
the same `eventId`. Consumers must deduplicate by
`eventId`.

The inventory row lock orders the movements of one
product, and the outbox identifier preserves that order.

Replayed, rejected, and rolled back movements
create no event.

## 6. Consequences

### Positive Consequences

- No committed movement goes unannounced.
- Broker failures do not affect the REST API.
- New consumers require no change in Inventory Management.
- Preserved domain independence and REST and gRPC contracts.

### Trade-offs

- Every consumer must handle duplicates.
- Events are eventually consistent with inventory.
- One event that the broker always rejects would
  block the events behind it until it is resolved.
- A publishing run holds one database connection
  while it waits for the broker.
- While publishing is disabled, rows accumulate and are
  all published when it is enabled.

## 7. Validation

The implementation is supported by:

- Integration tests with real PostgreSQL and Kafka containers.
- Tests of broker failure, ordered recovery, and rollback.
- A migration test with a separate application role, as in QA.
- Architecture boundary tests.

## 8. Follow-Up

Deferred work includes:

- Clean-up of published outbox rows.
- Broker authentication and encryption.
- A broker in the QA environment.
- Monitoring of pending outbox events.
