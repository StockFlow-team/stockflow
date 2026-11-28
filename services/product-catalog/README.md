
# Product Catalog Service

**Service ID:** MS-03

**Project:** StockFlow

**Related Jira Issue:** STF-17

## Responsibility

Product Catalog manages tenant-owned product definitions,
including product identification, SKU, name, description,
category, and lifecycle status.

Inventory quantities, batches, expiration dates, and stock
movements belong to Inventory Management.

## Architecture

The service follows Domain-Driven Design and hexagonal
architecture.

- Domain: Business entities and invariants.
- Application: Use cases and ports.
- Inbound adapters: REST and gRPC.
- Outbound adapters: PostgreSQL persistence.
- Configuration: Dependency injection and security.

The domain and application layers remain independent
of infrastructure frameworks.

## Technology Stack

- Java 21
- Spring Boot
- Gradle Kotlin DSL
- Gradle Wrapper
- PostgreSQL
- Spring JDBC
- Flyway
- Spring Security
- Protocol Buffers and gRPC
- Springdoc OpenAPI
- JUnit and Testcontainers
- Docker

## Build

Execute from the service directory on Windows:

    .\gradlew.bat clean build

On Linux:

    ./gradlew clean build

Docker must be available for integration tests.

## Local Deployment

Configure the local infrastructure .env file and generate
a unique STOCKFLOW_LOCAL_JWT_SECRET.

Execute from infrastructure/docker:

    docker compose -f compose.yaml -f compose.catalog.yaml up -d --build --wait

Verify the containers:

    docker compose -f compose.yaml -f compose.catalog.yaml ps

## Interfaces

- REST API: http://localhost:8081/api/v1/products
- Swagger UI: http://localhost:8081/swagger-ui/index.html
- Health: http://localhost:8081/actuator/health
- gRPC: localhost:9091

## REST Operations

| Method | Endpoint | Purpose |
| --- | --- | --- |
| POST | /api/v1/products | Register product |
| GET | /api/v1/products | List products |
| GET | /api/v1/products/{id} | Retrieve product |
| PUT | /api/v1/products/{id} | Update product |
| DELETE | /api/v1/products/{id} | Deactivate product |

## gRPC Contract

Contract location:

    contracts/proto/catalog/v1/product_catalog.proto

Operation:

    ProductCatalogService.ValidateProduct

The service validates product ownership and returns
the current lifecycle status.

## Data Ownership

The service exclusively owns the stockflow_catalog
PostgreSQL database.

Database schema changes are managed through Flyway.

Every product operation is scoped to the authenticated
tenant.

SKU uniqueness is enforced per tenant.

## Local Authentication

The local profile uses signed development JWTs.

Generate a token from the monorepo root using PowerShell:

    .\services\product-catalog\scripts\New-LocalToken.ps1 -TenantId "11111111-1111-4111-8111-111111111111"

Supported permissions:

- catalog.read
- catalog.write

Development JWTs are exclusively intended for local
testing and must not be used in QA or production.

## Testing

Unit tests validate domain invariants and use cases.

Integration tests validate PostgreSQL persistence,
REST operations, tenant isolation, authentication,
authorization, and gRPC communication.

## Known Limitations

- Production identity integration is pending.
- Distributed event publication is not implemented.
- Production TLS and internal service authentication
  infrastructure are pending.
- Cloud deployment will be implemented separately.

## Status

Initial development milestone.
