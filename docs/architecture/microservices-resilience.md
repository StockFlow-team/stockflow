# StockFlow Microservices Architecture and Resilience

| Property | Value |
|---|---|
| Related issue | STF-29 |
| Date | 2026-12-07 |
| Status | Implemented and locally validated |
| Scope | Product Catalog and Inventory Management |
| Target environment | QA |

## 1. Purpose

This document describes the architectural hardening
and synchronous communication resilience mechanisms
implemented in the existing StockFlow microservices.

The implementation preserves service independence,
domain responsibilities and existing business contracts.

## 2. Microservice Responsibilities

### Product Catalog

Product Catalog owns product identity, SKU management,
product information and product lifecycle operations.

Its domain model encapsulates product validation,
normalization, update and deactivation rules.

### Inventory Management

Inventory Management owns inventory quantities,
stock movements, movement history and inventory
consistency rules.

Product validation is performed through the
Product Catalog gRPC contract.

Each microservice owns its independent PostgreSQL database.

## 3. Architecture

Both microservices follow hexagonal architecture principles.

```mermaid
flowchart TD
    Client[StockFlow Client]
    Gateway[API Gateway]

    Client --> Gateway

    subgraph Inventory[Inventory Management]
        REST[REST Adapter]
        App[Inventory Application Service]
        Domain[Inventory Domain]
        Port[Product Gateway Port]
        CB[Resilience4j Circuit Breaker]
        GRPC[gRPC Client Adapter]
        RepoPort[Inventory Repository Port]
        JDBC[JDBC Repository]

        REST --> App
        App --> Domain
        App --> Port
        CB -. implements protection for .-> GRPC
        Port --> CB
        GRPC --> CatalogGRPC
        App --> RepoPort
        RepoPort --> JDBC
    end

    subgraph Catalog[Product Catalog]
        CatalogGRPC[gRPC Server Adapter]
        CatalogApp[Product Application Service]
        CatalogDomain[Product Domain]
        CatalogRepo[Product Repository]

        CatalogGRPC --> CatalogApp
        CatalogApp --> CatalogDomain
        CatalogApp --> CatalogRepo
    end

    Gateway --> REST
    Gateway --> CatalogREST[Catalog REST Adapter]
    CatalogREST --> CatalogApp

    JDBC --> InventoryDB[(Inventory PostgreSQL)]
    CatalogRepo --> CatalogDB[(Catalog PostgreSQL)]
```

The diagram represents runtime interactions.
Source-code dependency boundaries are enforced
through ports and adapters.

## 4. Architecture Validation

ArchUnit 1.4.1 has been introduced into both
microservices as a test-only dependency.

The architecture tests enforce the following rules:

- Domain classes must not depend on application,
  adapter or configuration packages.
- Domain classes must remain independent of
  infrastructure frameworks and generated contracts.
- Application classes must not depend directly on
  infrastructure adapters or configuration classes.
- Application classes must not directly depend on
  gRPC, JDBC or Resilience4j implementations.

Four architecture tests have been implemented,
two per microservice.

These rules provide automated architectural safeguards,
but do not constitute complete verification of DDD
or SOLID compliance.

## 5. Synchronous Communication

Inventory Management communicates with Product Catalog
through the versioned Protocol Buffers contract:

`contracts/proto/catalog/v1/product_catalog.proto`

The existing ValidateProduct RPC remains unchanged.

The request identifies the product.

The response provides its identity, SKU, name
and active status.

JWT metadata is propagated to Product Catalog.

Both tenant context and catalog.read authorization
are validated.

## 6. gRPC Deadlines

Each product validation request has a configurable deadline.

| Property | Default |
|---|---|
| stockflow.catalog.grpc.timeout-ms | 2000 ms |
| CATALOG_GRPC_TIMEOUT_MS | 2000 ms |

The existing deadline mechanism has been preserved.

Invalid non-positive deadline configurations
are rejected during adapter construction.

Automatic gRPC retry and hedging mechanisms
are explicitly disabled on the configured channel.

No application-level retry policy is introduced.

## 7. Circuit Breaker

Inventory Management uses Resilience4j Circuit Breaker
to protect synchronous product validation calls.

Dependency:

`io.github.resilience4j:resilience4j-circuitbreaker:2.4.0`

The circuit breaker is named productCatalog.

One circuit breaker instance is maintained per
Inventory Management application instance.

### 7.1. Configuration

| Parameter | Default |
|---|---:|
| Sliding window type | COUNT_BASED |
| Sliding window size | 10 |
| Minimum recorded calls | 5 |
| Failure rate threshold | 50% |
| Open state duration | 10 seconds |
| Half-open permitted calls | 2 |
| Automatic timed transition to half-open | Disabled |

After the open-state waiting period, a subsequent
permitted request triggers the half-open evaluation.

### 7.2. Environment Configuration

| Variable | Default |
|---|---:|
| CATALOG_CB_WINDOW_SIZE | 10 |
| CATALOG_CB_MINIMUM_CALLS | 5 |
| CATALOG_CB_FAILURE_RATE | 50 |
| CATALOG_CB_OPEN_WAIT_SECONDS | 10 |
| CATALOG_CB_HALF_OPEN_CALLS | 2 |

These parameters can be overridden without
recompiling the application.

### 7.3. State Transitions

```mermaid
stateDiagram-v2
    [*] --> CLOSED
    CLOSED --> OPEN: Failure threshold reached
    OPEN --> HALF_OPEN: Waiting period elapsed and request received
    HALF_OPEN --> CLOSED: Recovery evaluation successful
    HALF_OPEN --> OPEN: Recovery failure threshold reached
```

### 7.4. Failure Classification

The following gRPC statuses are excluded from
circuit breaker success and failure statistics:

- NOT_FOUND
- INVALID_ARGUMENT
- UNAUTHENTICATED
- PERMISSION_DENIED
- CANCELLED

Dependency availability failures, deadline expiration,
unexpected internal failures and invalid product
identity responses are recorded as failures.

Local authentication and tenant validation occur
before the protected downstream call.

### 7.5. Error Handling

| Condition | HTTP response |
|---|---:|
| Product not found | 404 |
| Invalid product reference | 400 |
| Authentication failure | 401 |
| Authorization failure | 403 |
| Inactive product receiving stock | 409 |
| Catalog unavailable | 503 |
| gRPC deadline exceeded | 503 |
| Circuit breaker open | 503 |

Existing REST error codes and response structures
are preserved.

Circuit breaker state transitions are recorded
through application logging.

## 8. Inventory Consistency

New inventory movements require successful
product validation before persistence.

Existing movement identifiers are checked first.

Previously registered movements can be replayed
without contacting Product Catalog, provided
their submitted data matches the original movement.

### 8.1. Transactional Persistence

Inventory persistence uses:

- READ_COMMITTED transaction isolation.
- A configured transaction timeout of 10 seconds.
- PostgreSQL transaction-level advisory locks.
- Idempotency verification after lock acquisition.
- SELECT FOR UPDATE row locking.
- Domain-level inventory validation.
- Atomic inventory update and movement insertion.

The product validation call occurs before
the inventory write transaction.

This avoids holding inventory row locks while
waiting for Product Catalog.

### 8.2. Failure Behavior

When mandatory product validation fails,
new inventory movements are not persisted.

When the circuit breaker is open, protected
downstream calls are rejected.

Previously committed movements remain unchanged.

Previously registered movements can still be replayed.

## 9. Validation Results

Local validation was performed on December 7, 2026.

| Microservice | Tests | Passed | Failed | Skipped |
|---|---:|---:|---:|---:|
| Product Catalog | 16 | 16 | 0 | 0 |
| Inventory Management | 32 | 32 | 0 | 0 |
| Total | 48 | 48 | 0 | 0 |

Both independent Gradle builds completed successfully.

Four architecture tests, seven circuit breaker
configuration tests and three additional resilience
integration scenarios were introduced.

Integration tests use PostgreSQL through Testcontainers
and a controlled gRPC test server.

The validated scenarios include:

- Successful downstream communication.
- Real gRPC deadline expiration.
- Downstream unavailability.
- Circuit breaker opening.
- Rejection without downstream invocation.
- Circuit breaker recovery.
- Business error exclusion.
- Inventory consistency during failures.
- Idempotent movement replay during an open circuit.

## 10. Known Limitations

- The current gRPC transport uses plaintext.
- Circuit breaker state is maintained independently
  by each application instance.
- Distributed atomicity between catalog validation
  and inventory persistence is not guaranteed.
- No dedicated downstream concurrency bulkhead
  has been introduced.
- Infrastructure-related exception codes currently
  coexist with domain exception codes.
- Failure scenarios were validated locally using
  a controlled gRPC server, not an AWS outage.
- Remote CI and operational QA validation remain
  subject to their corresponding execution stages.

These limitations will be addressed or evaluated
through the security, infrastructure, event-driven
architecture and performance work items.

## 11. Conclusion

StockFlow now includes automated architectural
safeguards and controlled synchronous dependency
failure handling.

The implementation establishes a stronger foundation
for further microservice expansion while preserving
existing business behavior and independent data ownership.
