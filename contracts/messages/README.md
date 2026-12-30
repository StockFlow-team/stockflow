# Message Contracts

JSON contracts of the tasks that StockFlow services request from one another
through RabbitMQ. [Event Contracts](../events/README.md) covers the facts that
services announce on Kafka.

| Queue | Sender | Receiver | Contract |
| --- | --- | --- | --- |
| `notifications.send` | Alert Management (MS-06) | Notification Delivery (MS-07) | [Schema](notifications/send.v1.schema.json), [example](notifications/send.v1.example.json) |
| `notifications.dead` | RabbitMQ, for each message that the receiver rejects without requeueing | Nobody. An operator can [send a message again](../../services/notification-management/README.md#send-a-failed-message-again) | Same message |

Alert Management owns the contract. It sends one request for each new alert.

`productName` and `productSku` are optional, and are left out when unknown.
Receivers treat a value that is too long as unknown instead of rejecting the
message.

## Queues

Messages are published to the default exchange with the queue name as routing
key. Every service that uses a queue declares it, always with these settings:

| Queue | Durable | Exclusive | Auto-delete | Arguments |
| --- | --- | --- | --- | --- |
| `notifications.send` | Yes | No | No | `x-dead-letter-exchange: ""` and `x-dead-letter-routing-key: "notifications.dead"` |
| `notifications.dead` | Yes | No | No | None |

RabbitMQ refuses a declaration that differs from the existing queue. Its listings
also show `x-queue-type: classic`, which the broker adds by itself.

## Delivery

- Messages are persistent, have the content type `application/json`, and carry
  the `messageId` of the body in the AMQP property of the same name.
- Delivery is at least once. The same message can arrive more than once, always
  with the same `messageId`, so receivers must deduplicate by `messageId`.
- A message is sent only after its alert is committed. It can arrive late if
  the broker was unavailable, so use `occurredAt` for business time.
- Notification Delivery rejects a message to `notifications.dead` when it is
  invalid or when its attempts are exhausted. A failed message that returns to
  `notifications.send` gets a new round of attempts.

## Versioning

- Adding an optional field keeps the version. Receivers must ignore fields they
  do not know.
- Any other change to a field requires a new schema file and the next
  `schemaVersion`. Update the receiver before the sender.
