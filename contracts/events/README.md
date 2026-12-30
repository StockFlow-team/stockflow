# Event Contracts

JSON contracts of the events that StockFlow services publish on Apache Kafka.

| Topic | Key | Owner | Contract |
| --- | --- | --- | --- |
| `inventory.stock-changed.v1` | `tenantId:productId` | Inventory Management (MS-04) | [Schema](inventory/stock-changed.v1.schema.json), [example](inventory/stock-changed.v1.example.json) |
| `monitoring.threshold-reached.v1` | `tenantId:productId` | Monitoring and Rules (MS-05) | [Schema](monitoring/threshold-reached.v1.schema.json), [example](monitoring/threshold-reached.v1.example.json) |

In both events, `productName` and `productSku` are optional, and are left out when
unknown. Consumers treat a value that is too long as unknown instead of skipping
the event.

## Delivery

- Delivery is at least once. The same event can arrive more than once, always
  with the same `eventId`, so consumers must deduplicate by `eventId`.
- Events with the same key keep the order in which their changes were
  committed. There is no order between different keys.
- An event is published only after its change is committed. It can arrive
  late if the broker was unavailable, so use `occurredAt` for business time.

## Versioning

- Adding an optional field keeps the version. Consumers must ignore fields
  they do not know.
- Removing or renaming a field, or changing its type or meaning, requires a new
  schema file and a new topic with the next version, such as
  `inventory.stock-changed.v2`. The owner publishes both until every consumer
  has moved.
