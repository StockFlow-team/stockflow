
# StockFlow

**Distributed Multi-Tenant Inventory Management Platform**

## Overview

StockFlow is a distributed inventory management platform designed to
help businesses register products, manage stock levels, track
expiration dates, and automate inventory-related processes.

The platform follows a multi-tenant model, allowing multiple businesses
to operate independently while maintaining secure isolation of their
inventory data.

The initial implementation establishes the foundations for product
management, transactional inventory operations, and distributed
communication between independently deployable microservices.

## Architecture

StockFlow follows a domain-driven microservices architecture combined
with a hybrid event-driven communication model.

The target architecture consists of ten independently deployable Java
Spring Boot microservices, service-owned persistence resources, and
eleven data stores, including distributed caching.

Internal communication combines synchronous gRPC interactions with
asynchronous messaging and business event distribution.

Web, mobile, and desktop applications consume authorized interfaces
provided by the same distributed backend.

The architecture prioritizes:

- Independent service deployment.
- Domain-driven service boundaries.
- Hexagonal Architecture.
- Database per Service.
- Multi-tenant data isolation.
- Contract-based communication.
- Transactional consistency.
- Idempotent operations.
- Concurrency control.
- Scalability and fault tolerance.
- Infrastructure reproducibility.
- Secure access and controlled releases.

### Current Architecture

The initial implementation consists of two functional microservices:

- MS-03: Product Catalog Service.
- MS-04: Inventory Management Service.

Product Catalog owns product definitions and exposes REST and gRPC
interfaces.

Inventory Management owns stock quantities and movement records,
using synchronous gRPC communication to validate product references
through Product Catalog.

Each microservice maintains its own PostgreSQL database.

Asynchronous communication and additional distributed components
will be introduced in subsequent development milestones.

## Repository Ownership

StockFlow is maintained within the StockFlow-team GitHub organization.

Repository: https://github.com/StockFlow-team/stockflow

The repository is private and accessible to authorized contributors.

Development changes are integrated through pull requests targeting
`develop`, validated through `qa`, and promoted to `main` following
the production approval policy.

## Repository Structure

| Directory | Purpose |
| --- | --- |
| `services/` | Independent Java Spring Boot microservices |
| `apps/` | Web, mobile, and desktop applications |
| `contracts/` | Protocol Buffers and event schemas |
| `infrastructure/docker/` | Local container infrastructure |
| `infrastructure/observability/` | Prometheus and Grafana configuration |
| `infrastructure/terraform/` | Infrastructure as Code |
| `infrastructure/kubernetes/` | Container orchestration configurations |
| `automation/n8n/` | Business automation workflows |
| `docs/` | Architecture, planning, governance, and operational documentation |
| `.github/` | Repository automation and contribution templates |

## Microservice Catalogue

| ID | Microservice | Implementation Status |
| --- | --- | --- |
| MS-01 | Identity and Access Service | Planned |
| MS-02 | Tenant Management Service | Planned |
| MS-03 | [Product Catalog Service](services/product-catalog/README.md) | Implemented |
| MS-04 | [Inventory Management Service](services/inventory-management/README.md) | Implemented |
| MS-05 | [Monitoring and Rules Service](services/monitoring-management/README.md) | Implemented |
| MS-06 | [Alert Management Service](services/alert-management/README.md) | Implemented |
| MS-07 | [Notification Delivery Service](services/notification-management/README.md) | Implemented |
| MS-08 | [Replenishment Planning Service](services/replenishment-management/README.md) | Implemented |
| MS-09 | Promotion Management Service | Planned |
| MS-10 | Inventory Reporting Service | Planned |

Implementation status refers to the current development scope
and does not imply production readiness.

## Current Microservice Responsibilities

### MS-03 — Product Catalog

Product Catalog is responsible for managing tenant-owned product
definitions and validating product references.

Current capabilities include:

- Product registration and retrieval.
- Product information updates.
- Logical product deactivation.
- Tenant-scoped SKU uniqueness.
- Multi-tenant data isolation.
- REST API exposure.
- Authenticated gRPC product validation.
- Independent PostgreSQL persistence.

Documentation: [Product Catalog Service](services/product-catalog/README.md)

### MS-04 — Inventory Management

Inventory Management is responsible for maintaining tenant-owned
stock quantities and recording inventory movements.

Current capabilities include:

- Stock entry and withdrawal registration.
- Inventory item retrieval.
- Movement history retrieval.
- Low-stock filtering.
- Insufficient stock protection.
- Idempotent movement registration.
- Transactional stock adjustments.
- Concurrent stock modification protection.
- Multi-tenant data isolation.
- Product validation through gRPC.
- Independent PostgreSQL persistence.

Documentation: [Inventory Management Service](services/inventory-management/README.md)

## Technology Stack

### Current Implementation

| Category | Technologies |
| --- | --- |
| Backend | Java 21, Spring Boot |
| Build Automation | Gradle, Gradle Wrapper |
| Persistence | PostgreSQL |
| Database Migrations | Flyway |
| Security | Spring Security, development JWTs |
| Synchronous Communication | gRPC, Protocol Buffers, REST |
| API Documentation | Springdoc OpenAPI |
| Testing | JUnit 5, Mockito, AssertJ, Testcontainers |
| Containerization | Docker, Docker Compose |
| Infrastructure as Code | Terraform configuration foundations |
| Local Automation Infrastructure | n8n |
| Local Email Testing | Mailpit |
| Local Observability | Micrometer, Prometheus, Grafana |
| Project Management | Jira |
| Version Control | Git, GitHub |
| Commit Convention | Conventional Commits |

### Target Architecture

| Category | Technologies |
| --- | --- |
| Additional Persistence | DynamoDB |
| Distributed Cache | Redis |
| Event Streaming | Apache Kafka |
| Asynchronous Messaging | RabbitMQ |
| Lightweight Messaging | MQTT |
| Real-Time Communication | WebSockets |
| Container Orchestration | Kubernetes, Amazon EKS |
| Cloud Infrastructure | AWS |
| Business Automation | n8n workflows |
| Cloud Monitoring | Prometheus, Grafana |
| CI/CD | GitHub Actions |

Additional technologies will be introduced incrementally according
to the approved development milestones.

## Initial Development Milestone

The current development milestone corresponds to
STF Sprint 3: Initial Develop.

Its objectives are:

| Objective | Status |
| --- | --- |
| Establish the monorepo and Git workflow | Completed |
| Prepare the local development infrastructure | Completed |
| Implement Product Catalog | Implemented |
| Implement Inventory Management | Implemented |
| Establish basic gRPC communication | Integrated |
| Integrate an n8n low-stock notification workflow | Pending |
| Configure initial automated tests | Implemented |
| Configure continuous integration | Pending |
| Validate and document the integrated implementation | In Progress |

Additional microservices and distributed infrastructure components
will be introduced in subsequent milestones.

## Local Development

### Prerequisites

The following tools are required for local development:

- Git.
- Java 21.
- Docker Desktop or a compatible Docker environment.
- Docker Compose.
- A code editor or Java development environment.

Each microservice includes its own Gradle Wrapper. A global Gradle
installation is not required.

Terraform is required when working with Infrastructure as Code.

### Environment Configuration

Local environment configuration is maintained in:

`infrastructure/docker/.env`

An environment template is provided in:

`infrastructure/docker/.env.example`

Create the local environment file from the provided template
if it does not already exist.

Configure the required database credentials and development
JWT signing secret before starting the services.

Real credentials and secrets must never be committed to
version control.

### Start the Local Environment

Execute from `infrastructure/docker`:

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml up -d --build --wait
```

### Validate Docker Compose Configuration

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml config --quiet
```

### Verify Container Status

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml ps
```

### Stop the Local Environment

```powershell
docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml down
```

Persistent database volumes are preserved by default.

Do not use the `-v` option unless permanent removal of local
persistent data is explicitly intended.

## Local Service Interfaces

| Service | Interface | Address |
| --- | --- | --- |
| Product Catalog | REST API | http://localhost:8081/api/v1/products |
| Product Catalog | Swagger UI | http://localhost:8081/swagger-ui/index.html |
| Product Catalog | Health | http://localhost:8081/actuator/health |
| Product Catalog | gRPC | localhost:9091 |
| Inventory Management | REST API | http://localhost:8082/api/v1/inventory |
| Inventory Management | Swagger UI | http://localhost:8082/swagger-ui/index.html |
| Inventory Management | Health | http://localhost:8082/actuator/health |
| Catalog Database | PostgreSQL | localhost:5433 |
| Inventory Database | PostgreSQL | localhost:5434 |
| n8n | Web Interface | http://localhost:5678 |
| Mailpit | Web Interface | http://localhost:8025 |
| Mailpit | SMTP | localhost:1025 |

These interfaces are intended for local development and testing.

## Distributed Communication

Inventory Management communicates synchronously with Product
Catalog through gRPC.

The shared Protocol Buffers contract is located at:

`contracts/proto/catalog/v1/product_catalog.proto`

Within Docker, Inventory Management accesses Product Catalog
through the following internal service address:

`product-catalog:9091`

The services share an application communication network while
maintaining separate database networks.

No microservice is permitted to access the private database
owned by another microservice.

## Build Strategy

Each microservice maintains an independent Gradle build
configuration and Gradle Wrapper.

Services must remain independently buildable, testable,
and deployable.

The monorepo centralizes source code and shared development
conventions without introducing shared database ownership
or mandatory joint deployment.

### Build Product Catalog

From the repository root:

```powershell
Set-Location services/product-catalog
.\gradlew.bat clean build
```

### Build Inventory Management

From the repository root:

```powershell
Set-Location services/inventory-management
.\gradlew.bat clean build
```

Docker must be available when running integration tests that
depend on Testcontainers.

## Testing Strategy

StockFlow uses multiple testing levels to validate business
rules, application behavior, and infrastructure integration.

The current testing scope includes:

- Domain unit tests.
- Application unit tests.
- PostgreSQL integration tests.
- REST API validation.
- gRPC integration tests.
- Authentication and authorization tests.
- Multi-tenant isolation tests.
- Idempotency tests.
- Transactional consistency tests.
- Concurrent inventory modification tests.

Execute the following command from the corresponding service
directory:

```powershell
.\gradlew.bat test
```

Generated HTML test reports are available within each service:

`build/reports/tests/test/index.html`

Manual distributed validation complements automated tests by
exercising the communication between deployed microservices.

## Branching Strategy

| Branch | Responsibility |
| --- | --- |
| `main` | Stable and approved production releases |
| `qa` | Complete validated platform |
| `qa-release` | Cumulative production increments selected from QA |
| `develop` | Development and continuous integration |
| `feature/*` | Jira-based feature and implementation tasks |
| `fix/*` | Defect corrections |

The standard promotion workflow is:

`feature/*` -> `develop` -> `qa` -> `main`

For smaller reviews, use `qa` -> `qa-release` -> `main` under the
[incremental promotion procedure](docs/governance/release-governance.md#6-production-promotion).
Both paths require instructor approval for each production merge.

## Contribution Guidelines

All contributions must follow the documented development
workflow, Conventional Commits specification, and Jira
traceability conventions.

See:

- [Contribution Guidelines](CONTRIBUTING.md)
- [Production Approval Policy](docs/governance/production-approval-policy.md)

## Security

Sensitive configuration values must never be committed
to the repository.

Environment configuration templates are provided to support
reproducible local development without exposing real credentials.

Each microservice is responsible for enforcing its security
requirements and maintaining isolation of tenant-owned data.

The current implementation uses signed development JWTs
to authenticate and authorize requests.

Tenant identifiers are derived from authenticated security
contexts rather than trusted directly from client request bodies.

The local authentication mechanism must not be used in production.

Production identity management, secret management, and secure
inter-service communication will be addressed in subsequent
development milestones.

## Current Limitations

The following capabilities remain pending:

- Implementation of the remaining eight microservices.
- Production identity and tenant management.
- Batch and expiration management.
- Event-driven business communication.
- Transactional Outbox integration.
- Distributed caching.
- Message broker integration.
- n8n business workflow integration.
- Web, mobile, and desktop application development.
- Continuous deployment pipelines.
- Metrics, dashboards and alerts in QA and Production. They are [local only](docs/runbooks/observability.md).
- Production-grade security configuration.

## Development Status

**Status: Initial Development — Core Microservices Implemented**

The repository contains the foundational implementation of
Product Catalog and Inventory Management, supported by independent
databases, local container infrastructure, and synchronous
distributed communication.

The local stack can also run Prometheus and Grafana, with one dashboard
and two alert rules for the eight services. See the
[observability runbook](docs/runbooks/observability.md).

The next development activities focus on integrated business
automation, continuous integration, and milestone validation.

StockFlow will continue evolving toward its complete hybrid
event-driven distributed architecture.

---

**StockFlow — Distributed Multi-Tenant Inventory Management Platform**


## Monorepo Development

StockFlow uses npm Workspaces and Turborepo to manage
frontend applications and shared packages.

Backend microservices retain independent Gradle
Wrapper configurations.

### Frontend Prerequisites

- Node.js 24
- npm 11.12.1 recommended

### Install Dependencies

Execute from the repository root:

```bash
npm ci
```

### Development Commands

| Command | Description |
|---|---|
| npm run dev -- --filter=web | Start the web development server |
| npm run lint | Execute frontend lint tasks |
| npm run test | Execute frontend unit tests |
| npm run build | Build frontend workspaces |
| npm run build -- --force | Build without restoring cached results |

### Shared Packages

| Package | Description |
|---|---|
| @stockflow/types | Shared frontend data contracts |
| @stockflow/api-client | Shared HTTP client and business API operations |
| @stockflow/ui | Shared Material UI theme |

Desktop and Mobile applications are planned consumers
of these shared packages.

### Engineering Documentation

- [Engineering Standards](docs/standards/engineering-standards.md)
- [ADR-001: Monorepo Orchestration](docs/adr/ADR-001-monorepo-orchestration.md)

### Microservices Architecture and Resilience

- [Microservices Architecture and Resilience](docs/architecture/microservices-resilience.md)
- [ADR-002: Synchronous Communication Resilience](docs/adr/ADR-002-synchronous-communication-resilience.md)
- [Resilience Validation Runbook](docs/runbooks/resilience-validation.md)

### CI/CD and Release Governance

- [CI/CD Pipeline Architecture](docs/architecture/cicd-pipeline.md)
- [ADR-003: CI Artifact Reuse](docs/adr/ADR-003-ci-artifact-reuse.md)
- [Release Governance](docs/governance/release-governance.md)
- [Pipeline Validation Runbook](docs/runbooks/pipeline-validation.md)

### Container Artifact Management

- [Container Artifact Management](docs/architecture/container-artifact-management.md)
- [ADR-004: Immutable Container Artifacts](docs/adr/ADR-004-immutable-container-artifacts.md)
- [Container Release Policy](docs/governance/container-release-policy.md)

### AWS Infrastructure

- [Deploy StockFlow to AWS QA](docs/runbooks/qa-deployment.md)
- [AWS Infrastructure](docs/architecture/terraform-infrastructure.md)
- [ADR-008: One Platform Definition and Images Identified by Their Source](docs/adr/ADR-008-one-platform-definition.md)
- [ADR-005: Terraform Ownership and Remote State](docs/adr/ADR-005-terraform-modular-infrastructure.md)
- [Infrastructure Change Policy](docs/governance/infrastructure-change-policy.md)
- [Terraform Operations](docs/runbooks/terraform-operations.md)
