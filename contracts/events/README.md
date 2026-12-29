# Event Contracts

JSON contracts of the events that StockFlow services publish on Apache Kafka.

| Topic | Key | Owner | Contract |
| --- | --- | --- | --- |
| `inventory.stock-changed.v1` | `tenantId:productId` | Inventory Management (MS-04) | [Schema](inventory/stock-changed.v1.schema.json), [example](inventory/stock-changed.v1.example.json) |

## Delivery

- Delivery is at least once. The same event can arrive more than once, always
  with the same `eventId`, so consumers must deduplicate by `eventId`.
- Events with the same key keep the order in which their movements were
  committed. There is no order between different keys.
- An event is published only after its movement is committed. It can arrive
  late if the broker was unavailable, so use `occurredAt` for business time.

## Versioning

- Adding an optional field keeps the version. Consumers must ignore fields
  they do not know.
- Removing or renaming a field, or changing its type or meaning, requires a new
  schema file and a new topic with the next version, such as
  `inventory.stock-changed.v2`. The owner publishes both until every consumer
  has moved.
