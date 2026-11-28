
# StockFlow

**Distributed Multi-Tenant Inventory Management Platform**

## Overview

StockFlow is a distributed inventory management platform designed to help businesses register products, manage stock levels, track expiration dates, and automate inventory-related processes.

The platform follows a multi-tenant model, allowing multiple businesses to operate independently while maintaining secure isolation of their inventory data.

## Architecture

StockFlow follows a domain-driven microservices architecture combined with a hybrid event-driven communication model.

The target architecture consists of ten independently deployable Java Spring Boot microservices, service-owned persistence resources, and eleven data stores, including distributed caching.

Internal communication combines synchronous gRPC interactions with asynchronous messaging and business event distribution.

Web, mobile, and desktop applications consume authorized interfaces provided by the same distributed backend.

The architecture prioritizes:

- Independent service deployment.
- Domain-driven service boundaries.
- Database per Service.
- Multi-tenant data isolation.
- Contract-based communication.
- Scalability and fault tolerance.
- Infrastructure reproducibility.
- Secure access and controlled releases.

## Repository Ownership

StockFlow is maintained within the StockFlow-team GitHub organization.

Repository: https://github.com/StockFlow-team/stockflow

The repository is private and accessible to authorized contributors.

Development changes are integrated through pull requests targeting `develop`, validated through `qa`, and promoted to `main` following the production approval policy.

## Repository Structure

| Directory | Purpose |
| --- | --- |
| `services/` | Independent Java Spring Boot microservices |
| `apps/` | Web, mobile, and desktop applications |
| `contracts/` | Protocol Buffers and event schemas |
| `infrastructure/docker/` | Local container infrastructure |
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
| MS-03 | Product Catalog Service | Current milestone |
| MS-04 | Inventory Management Service | Current milestone |
| MS-05 | Monitoring and Rules Service | Planned |
| MS-06 | Alert Management Service | Planned |
| MS-07 | Notification Delivery Service | Planned |
| MS-08 | Replenishment Planning Service | Planned |
| MS-09 | Promotion Management Service | Planned |
| MS-10 | Inventory Reporting Service | Planned |

## Technology Stack

The following technologies form part of the target architecture.

| Category | Technologies |
| --- | --- |
| Backend | Java, Spring Boot |
| Build Automation | Gradle, Gradle Wrapper |
| Persistence | PostgreSQL, DynamoDB |
| Distributed Cache | Redis |
| Synchronous Communication | gRPC, Protocol Buffers, REST |
| Event Streaming | Apache Kafka |
| Asynchronous Messaging | RabbitMQ |
| Lightweight Messaging | MQTT |
| Real-Time Communication | WebSockets |
| Containerization | Docker, Docker Compose |
| Infrastructure as Code | Terraform |
| Container Orchestration | Kubernetes, Amazon EKS |
| Cloud Infrastructure | AWS |
| Business Automation | n8n |
| Monitoring | Prometheus, Grafana |
| CI/CD | GitHub Actions |
| Project Management | Jira |
| Version Control | Git, GitHub |
| Commit Convention | Conventional Commits |

Technologies will be introduced incrementally according to the approved development milestones.

## Initial Development Milestone

The current development milestone corresponds to STF Sprint 3: Initial Develop.

Its objectives are:

1. Establish the monorepo and Git workflow.
2. Prepare the local development infrastructure.
3. Implement the Product Catalog microservice.
4. Implement the Inventory Management microservice.
5. Establish basic gRPC communication between both services.
6. Integrate an n8n low-stock notification workflow.
7. Configure initial automated tests and continuous integration.
8. Validate and document the integrated implementation.

Additional microservices and distributed infrastructure components will be introduced in subsequent milestones.

## Build Strategy

Each microservice maintains an independent Gradle build configuration and Gradle Wrapper.

Services must remain independently buildable, testable, and deployable.

The monorepo centralizes source code and shared development conventions without introducing shared database ownership or mandatory joint deployment.

## Branching Strategy

| Branch | Responsibility |
| --- | --- |
| `main` | Stable and approved production releases |
| `qa` | Release candidate validation and quality assurance |
| `develop` | Development and continuous integration |
| `feature/*` | Jira-based feature and implementation tasks |
| `fix/*` | Defect corrections |

The standard promotion workflow is:

`feature/*` -> `develop` -> `qa` -> `main`

Production changes require the designated production review and approval process.

## Contribution Guidelines

All contributions must follow the documented development workflow, Conventional Commits specification, and Jira traceability conventions.

See:

- [Contribution Guidelines](CONTRIBUTING.md)
- [Production Approval Policy](docs/governance/production-approval-policy.md)

## Security

Sensitive configuration values must never be committed to the repository.

Environment configuration templates are provided to support reproducible local development without exposing real credentials.

Each microservice is responsible for enforcing its security requirements and maintaining isolation of tenant-owned data.

## Development Status

**Status: Initial Development**

The repository is currently being initialized.

Microservice implementations, infrastructure configurations, automated workflows, and execution instructions will be incorporated as the corresponding development tasks are completed.
