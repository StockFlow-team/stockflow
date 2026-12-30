
# Inventory Management Service

| Metadata | Value |
| --- | --- |
| Project | StockFlow |
| Service ID | MS-04 |
| Service Name | Inventory Management |
| Related Jira Issue | STF-18 |
| Architecture | Hexagonal Architecture / DDD |
| Version | 0.1.0 |
| Status | Initial Development Milestone |

## 1. Overview

Inventory Management is responsible for maintaining tenant-owned
stock quantities and recording inventory movements within the
StockFlow platform.

The service ensures inventory consistency through transactional
operations, concurrency control, idempotency, and domain-level
business validation.

Product definitions remain exclusively owned by the Product
Catalog microservice.

## 2. Architecture

The service follows Domain-Driven Design (DDD) and Hexagonal
Architecture, separating business logic from infrastructure
and external communication mechanisms.

The internal architecture is organized into the following layers:

- **Domain:** Business entities, rules, and domain exceptions.
- **Application:** Use cases, application services, and ports.
- **Inbound Adapters:** REST controllers and request validation.
- **Outbound Adapters:** PostgreSQL persistence and gRPC clients.
- **Configuration:** Security, dependency wiring, and infrastructure.

This separation improves maintainability, testability, and
independence from external technologies.

## 3. Technology Stack

| Technology | Purpose |
| --- | --- |
| Java 21 | Programming language |
| Spring Boot | Application framework |
| Gradle Wrapper | Build and dependency management |
| PostgreSQL | Relational persistence |
| Spring JDBC | Database access |
| Flyway | Database schema migrations |
| Spring Security | Authentication and authorization |
| JWT | Stateless authentication |
| Protocol Buffers | Distributed service contracts |
| gRPC | Synchronous inter-service communication |
| Springdoc OpenAPI | REST API documentation |
| JUnit 5 | Automated testing |
| Mockito | Unit testing and dependency mocking |
| AssertJ | Fluent test assertions |
| Testcontainers | Infrastructure integration testing |
| Docker | Containerization |
| Docker Compose | Local service orchestration |

## 4. Business Rules

The following business rules govern inventory operations:

- Stock quantities cannot become negative.
- Movement quantities must be strictly positive.
- Product references must be validated through Product Catalog.
- Only active products can receive inventory adjustments.
- Inventory operations must be scoped to the authenticated tenant.
- Duplicate movements must not modify stock twice.
- Reusing a movement identifier with different data is rejected.
- Stock updates and movement records must be transactional.
- Concurrent operations must preserve inventory consistency.
- Movement history must remain traceable.

### Movement Types

| Type | Description |
| --- | --- |
| IN | Increases the available stock quantity |
| OUT | Decreases the available stock quantity |

## 5. REST Interfaces

Base path:

`/api/v1/inventory`

| Method | Endpoint | Purpose |
| --- | --- | --- |
| POST | `/movements` | Register an inventory movement |
| GET | `/movements` | Retrieve movement history |
| GET | `/movements?productId={productId}` | Retrieve product movement history |
| GET | `/items` | List inventory items |
| GET | `/items/{productId}` | Retrieve product stock |
| GET | `/items?maxQuantity=10` | Query low-stock items |

### Example Movement Request

```json
{
  "movementId": "11111111-1111-4111-8111-111111111111",
  "productId": "22222222-2222-4222-8222-222222222222",
  "type": "IN",
  "quantity": 100
}
```

The product identifier must reference an active product owned
by the authenticated tenant.

The tenant identifier is obtained from the authenticated JWT
and must not be supplied through the request body.

### HTTP Response Codes

| Status | Description |
| --- | --- |
| 200 OK | Successful retrieval or idempotent replay |
| 201 Created | Inventory movement registered |
| 400 Bad Request | Invalid request data |
| 401 Unauthorized | Missing or invalid authentication |
| 403 Forbidden | Insufficient permissions |
| 404 Not Found | Product or inventory resource not found |
| 409 Conflict | Business rule or idempotency conflict |
| 503 Service Unavailable | Product Catalog dependency unavailable |

## 6. Distributed Communication

Inventory Management consumes the Product Catalog gRPC contract
to validate product references through the `ValidateProduct`
operation.

Shared contract location, relative to the repository root:

`contracts/proto/catalog/v1/product_catalog.proto`

### Communication Flow

1. The client submits an authenticated REST request.
2. Inventory Management validates the request.
3. Product Catalog validates the product through gRPC.
4. Inventory Management applies the stock adjustment.
5. PostgreSQL persists the movement, updated stock, and outbox event.
6. The service returns the operation result.
7. A scheduled publisher sends the event to Kafka.

Inventory Management does not access the Product Catalog
database directly.

### Local Docker Communication

| Dependency | Address | Protocol |
| --- | --- | --- |
| Product Catalog | `product-catalog:9091` | gRPC |
| Inventory Database | `inventory-db:5432` | PostgreSQL |
| Event Broker | `kafka:9092` | Kafka |

The default gRPC timeout is 2000 milliseconds.

### Published Events

| Topic | Key | Published When |
| --- | --- | --- |
| `inventory.stock-changed.v1` | `tenantId:productId` | A stock movement is committed |

The event includes the product name and SKU that Product
Catalog returned when it validated the movement.

Event contracts, relative to the repository root:

`contracts/events/README.md`

Delivery is at least once, so consumers must deduplicate
by `eventId`. Events of one product keep their order.

Movements are accepted while Kafka is unavailable. Their
events are published in order when it returns.

See [ADR-006](../../docs/adr/ADR-006-event-publishing-transactional-outbox.md)
for the design decision.

## 7. Data Ownership

The service exclusively owns the `stockflow_inventory`
PostgreSQL database.

Database schema migrations are managed through Flyway.

The service follows the Database per Service pattern,
ensuring that persistence remains independent of other
StockFlow microservices.

Inventory data is logically isolated by tenant.

### Transactional Consistency

Stock adjustments, movement records, and outbox events
must be committed within the same local database transaction.

Failed operations must not produce partial inventory updates.

### Transactional Outbox

Each new movement inserts one row into `outbox_events`.
Replayed and rejected movements insert none.

The publisher sets `published_at` once Kafka acknowledges
the event. Rows are written even when publishing is
disabled, and published rows are not removed yet.

### Concurrency Control

Concurrent stock adjustments must preserve inventory
consistency and prevent overselling.

PostgreSQL row-level locking is used to serialize competing
stock modifications.

### Idempotency

Each inventory movement has a unique identifier.

Repeated requests with identical movement data return the
original result without applying the stock adjustment again.

Conflicting requests using an existing movement identifier
are rejected.

## 8. Configuration

Runtime configuration is supplied through environment
variables.

| Variable | Purpose | Local Docker Value |
| --- | --- | --- |
| SPRING_PROFILES_ACTIVE | Active Spring profile | local |
| INVENTORY_HTTP_HOST | HTTP bind address | 0.0.0.0 |
| INVENTORY_HTTP_PORT | HTTP server port | 8082 |
| INVENTORY_JDBC_URL | PostgreSQL connection URL | jdbc:postgresql://inventory-db:5432/stockflow_inventory |
| INVENTORY_DB_USER | Database username | inventory_dev |
| INVENTORY_DB_PASSWORD | Database password | Environment secret |
| CATALOG_GRPC_HOST | Product Catalog hostname | product-catalog |
| PRODUCT_CATALOG_GRPC_PORT | Product Catalog gRPC port | 9091 |
| CATALOG_GRPC_TIMEOUT_MS | gRPC request timeout | 2000 |
| INVENTORY_EVENTS_ENABLED | Event publishing, disabled by default | true |
| INVENTORY_EVENTS_INTERVAL_MS | Delay between publishing runs | 1000 (default) |
| KAFKA_BOOTSTRAP_SERVERS | Kafka broker address | kafka:9092 |
| STOCKFLOW_LOCAL_JWT_SECRET | Development JWT signing secret | Environment secret |
| TZ | Container time zone | America/Guayaquil |

Local secrets must be configured through the infrastructure
`.env` file and must never be committed to version control.

## 9. Build and Testing

### Prerequisites

- Java 21
- Docker Desktop
- Docker Compose
- Git

The Gradle Wrapper is included in the service directory.

### Build

Execute from `services/inventory-management`:

```powershell
.\gradlew.bat clean build
```

### Execute All Tests

```powershell
.\gradlew.bat test
```

### Domain Unit Tests

```powershell
.\gradlew.bat test --tests "*InventoryItemTest"
```

### Application Unit Tests

```powershell
.\gradlew.bat test --tests "*InventoryServiceTest"
```

### Integration Tests

```powershell
.\gradlew.bat test --tests "*InventoryIntegrationTest"
```

Docker must be available when executing integration tests
because PostgreSQL is provisioned through Testcontainers.

### Test Coverage Scope

- Inventory movement registration.
- Stock calculation.
- Insufficient stock rejection.
- Invalid movement validation.
- Idempotent request handling.
- Idempotency conflict detection.
- Multi-tenant isolation.
- Authentication and authorization.
- Product Catalog dependency validation.
- Concurrent stock adjustments.

### Test Reports

The generated HTML test report is available at:

`build/reports/tests/test/index.html`

## 10. Local Deployment

Execute from `infrastructure/docker`:

### Validate Docker Compose Configuration

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml config --quiet
```

### Build and Start Services

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml up -d --build --wait
```

### Verify Container Status

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml ps
```

### Inspect Service Logs

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml logs --tail=100 inventory-management
```

## 11. Local Interfaces

| Interface | URL |
| --- | --- |
| REST API | http://localhost:8082/api/v1/inventory |
| Swagger UI | http://localhost:8082/swagger-ui/index.html |
| Health Check | http://localhost:8082/actuator/health |
| Liveness | http://localhost:8082/actuator/health/liveness |
| Readiness | http://localhost:8082/actuator/health/readiness |

## 12. Security

The local profile uses signed development JWTs for
authentication and authorization.

### Required Permissions

| Permission | Purpose |
| --- | --- |
| inventory.read | Retrieve inventory information |
| inventory.write | Register inventory movements |
| catalog.read | Validate product references through gRPC |

Inventory operations must derive tenant ownership from
the authenticated token.

Authenticated product validation requires the appropriate
Product Catalog permission when forwarding the development
token.

The local JWT mechanism is intended exclusively for
development and testing environments.

It must not be used in production.

## 13. Architectural Patterns

| Pattern | Application |
| --- | --- |
| Domain-Driven Design | Encapsulation of inventory business rules |
| Hexagonal Architecture | Separation of domain and infrastructure |
| Database per Service | Independent inventory persistence |
| Idempotent Operations | Prevention of duplicate stock adjustments |
| Transactional Consistency | Atomic stock and movement persistence |
| Row-Level Locking | Concurrent stock modification protection |
| Multi-Tenancy | Logical isolation of business data |
| Synchronous Communication | Product validation through gRPC |

## 14. Known Limitations

The following capabilities are outside the current
development milestone and remain pending:

- Batch and expiration management.
- Multiple warehouse management.
- Event consumption from other services.
- Clean-up of published outbox events.
- Message broker authentication and QA deployment.
- n8n business workflow integration.
- Production identity provider integration.
- Production-grade inter-service security.
- AWS infrastructure deployment.
- CI/CD pipeline integration.

## 15. Development Status

Inventory Management represents the initial implementation
of the StockFlow inventory bounded context.

The current milestone establishes the foundations for
tenant-scoped inventory management, transactional stock
adjustments, synchronous distributed communication, and
inventory consistency.

Future milestones will extend the service through
event-driven integration, operational automation, and
cloud-native deployment.

---

**StockFlow — Distributed Inventory Management Platform**

## Downstream Resilience

Product Catalog communication is protected by
Resilience4j Circuit Breaker.

The existing configurable gRPC deadline is preserved.

Automatic gRPC retry and hedging are disabled.

### Circuit Breaker Configuration

| Environment Variable | Default |
|---|---:|
| CATALOG_CB_WINDOW_SIZE | 10 |
| CATALOG_CB_MINIMUM_CALLS | 5 |
| CATALOG_CB_FAILURE_RATE | 50 |
| CATALOG_CB_OPEN_WAIT_SECONDS | 10 |
| CATALOG_CB_HALF_OPEN_CALLS | 2 |

When Product Catalog is unavailable, new movements
requiring product validation are rejected with HTTP 503.

Previously committed movements can be replayed
without contacting Product Catalog.

See the [Resilience Validation Runbook](../../docs/runbooks/resilience-validation.md)
for validation instructions.
