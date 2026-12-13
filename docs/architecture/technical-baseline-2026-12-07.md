# StockFlow Technical Baseline

| Property | Value |
|---|---|
| Assessment date | 2026-12-07 |
| Related issue | STF-27 |
| Project | StockFlow |
| Development stage | Technical Foundation |
| Existing business microservices | 2 |
| Assessment scope | Repository, application and infrastructure inventory |

## 1. Purpose

This document establishes the technical baseline of StockFlow
before introducing architectural, infrastructure and operational
improvements.

The assessment provides a reference for subsequent engineering
activities while preserving the existing application and
infrastructure.

The baseline distinguishes verified configurations, historical
deployment evidence and pending operational validations.

## 2. Project Overview

StockFlow is a distributed, multi-tenant inventory management
platform designed to provide independent inventory management
capabilities for multiple businesses.

The current implementation includes two business microservices:

- MS-03: Product Catalog.
- MS-04: Inventory Management.

The platform also includes an initial web application and
an n8n business automation workflow.

The next development milestone targets four business
microservices in total.

## 3. Development Environment

The following development tools were verified:

| Tool | Version |
|---|---|
| Git | 2.53.0 |
| Java - Eclipse Temurin | 21.0.13.1 LTS |
| Node.js | 24.15.0 |
| npm | 11.12.1 |
| Docker | 29.9.3 |
| Docker Compose | 5.7.1 |
| Terraform | 1.17.2 |
| AWS CLI | 2.42.5 |

Each backend microservice maintains an independent Gradle Wrapper.

No development tool upgrades were required during this assessment.

## 4. Source Control Baseline

### 4.1. Repository

- Organization: StockFlow-team.
- Repository: stockflow.
- Repository strategy: Monorepo.
- Commit convention: Conventional Commits.

### 4.2. Branching Strategy

| Branch | Responsibility |
|---|---|
| develop | Development integration |
| qa | Quality assurance and release validation |
| main | Approved production releases |
| feature/STF-* | Independent work items |

Historical feature branches are retained.

### 4.3. Verified Branch References

The following references were recorded before the baseline
documentation was introduced.

| Branch | Commit |
|---|---|
| develop | f267352e7f99e74cf5f94f5bc8e0693217cc7722 |
| qa | 4660917b8b65e1dea992a39df9821a3711fb266e |
| main | e85d1d138a1bd7a9e0bce4276d942215ddc1f3a0 |

All three local permanent branches were synchronized with
their corresponding remote branches during the assessment.

The local working tree was clean.

These references identify the source control baseline and
must not be interpreted as verified running container versions.

### 4.4. Production Release Governance

Pull Request #15 remains open and proposes the promotion
of the QA branch to main.

- Release candidate: v0.1.0.
- Source branch: qa.
- Target branch: main.
- Commits: 42.
- Changed files: 189.
- Reported checks: 10.
- Required approval: At least one approving review.
- Production approval: Pending.

The main branch remains at the initial commit.

Production infrastructure has been provisioned, but an
approved application release has not been integrated into main.

Production runtime deployment remains subject to verification.

## 5. Monorepo Structure

```text
stockflow/
├── .github/
├── apps/
├── automation/
├── contracts/
├── docs/
├── infrastructure/
├── services/
├── tests/
├── .editorconfig
├── .gitattributes
├── .gitignore
├── .gitmessage
├── CONTRIBUTING.md
└── README.md
```

The repository separates business services, client applications,
communication contracts, infrastructure, automation, testing
and technical documentation.

Existing repository configuration files provide a foundation
for subsequent engineering standardization.

## 6. Application Baseline

### 6.1. Product Catalog

- Java and Spring Boot.
- Independent Gradle configuration.
- Independent Dockerfile.
- Domain and application layers.
- Input and output ports.
- REST and gRPC adapters.
- JDBC persistence adapter.
- JWT-related security configuration.
- Independent PostgreSQL database design.

### 6.2. Inventory Management

- Java and Spring Boot.
- Independent Gradle configuration.
- Independent Dockerfile.
- Domain and application layers.
- Input and output ports.
- REST input adapter.
- gRPC Product Catalog gateway.
- JDBC persistence adapter.
- JWT-related security configuration.
- Independent PostgreSQL database design.

Both services exhibit a package structure consistent with
hexagonal architecture.

Detailed dependency analysis, SOLID validation, domain
invariants and resilience behavior will be assessed under STF-29.

### 6.3. Client Applications

| Application | Implementation status |
|---|---|
| Web | Initial implementation available |
| Mobile | Repository placeholder |
| Desktop | Repository placeholder |

The web application uses React, TypeScript, Vite and
Material UI.

The mobile and desktop applications are reserved for
subsequent implementation.

## 7. Communication Architecture

The existing implementation includes:

- REST communication between application clients and services.
- Synchronous gRPC communication from Inventory Management
  to Product Catalog.
- JWT-based API authentication.
- HTTP-based business automation integration.
- SMTP-based email testing.

The existing Protocol Buffers contract is located at:

`contracts/proto/catalog/v1/product_catalog.proto`

Additional messaging technologies and event-driven
communication will be introduced during subsequent
development iterations.

## 8. Application Architecture Reference

The following diagram represents the existing application
design and previously validated QA deployment topology.

It does not constitute a current remote runtime inventory.

```mermaid
flowchart TD
    Client[Web Browser] --> Entry[Public Entry Point]

    subgraph AWS[AWS QA Account]
        Entry --> EIP[Elastic IP]
        EIP --> Gateway

        subgraph EC2[Amazon EC2 - Docker Compose]
            Gateway[Caddy Web Gateway]
            Web[React Web Application]

            Catalog[Product Catalog]
            Inventory[Inventory Management]

            CatalogDB[(Catalog PostgreSQL)]
            InventoryDB[(Inventory PostgreSQL)]

            Automation[n8n]
            Mailpit[Mailpit]

            Gateway --> Web
            Gateway -->|REST / JWT| Catalog
            Gateway -->|REST / JWT| Inventory

            Inventory -->|gRPC| Catalog

            Catalog -->|JDBC| CatalogDB
            Inventory -->|JDBC| InventoryDB

            Automation -->|REST / JWT| Inventory
            Automation -->|SMTP| Mailpit
        end
    end
```

Amazon ECS, ECR, AWS API Gateway and load balancing
are not represented as currently verified deployment components.

Their integration is part of the Technical Foundation roadmap.

## 9. Existing Quality Assurance Mechanisms

### 9.1. Backend Tests

The following test classes were identified:

Product Catalog:

- ProductTest.
- ProductServiceTest.
- ProductCatalogIntegrationTest.

Inventory Management:

- InventoryItemTest.
- InventoryServiceTest.
- InventoryIntegrationTest.

The presence of these files was verified.

A complete assessment of test coverage, execution results
and architectural correctness is outside the inventory scope.

### 9.2. Continuous Integration

The existing GitHub Actions workflow is:

`.github/workflows/quality-gates.yml`

Workflow name:

`StockFlow Quality Gates`

The workflow inventory identified:

- Java environment configuration.
- Node.js environment configuration.
- Backend validation jobs.
- Frontend validation jobs.
- k6 integration.
- Artifact upload actions.
- Job dependencies.
- Workflow permissions.
- Concurrency configuration.

The existing workflow will be consolidated under STF-20.

Container artifact publishing and deployment automation
will be addressed under STF-30 and STF-33.

## 10. AWS Infrastructure Baseline

### 10.1. Environment Comparison

| Component | QA | Production |
|---|---|---|
| AWS account | Independent QA account | Independent Production account |
| AWS profile | stockflow-qa | stockflow-prod |
| Region | us-east-1 | us-east-1 |
| EC2 instance | stockflow-qa-server | stockflow-production-server |
| Instance type | t3.medium | t3.medium |
| Instance state at assessment | Running | Running |
| Elastic IP association | Verified | Verified |
| Terraform state bucket | Available | Available |
| Web release bucket | Available | Not observed |
| Application release | Previously validated in QA | Approved release pending |

Both AWS profiles were successfully authenticated.

The AWS account identifiers were confirmed to be different.

The current environments use equivalent initial compute
capacity but maintain independent AWS resources.

### 10.2. Infrastructure Topology

```mermaid
flowchart TB
    subgraph QA[Independent QA AWS Account]
        QState[(S3 Terraform State)]
        subgraph QVPC[QA VPC]
            subgraph QSubnet[Public Subnet]
                QIP[Elastic IP]
                QEC2[QA EC2 Instance]
                QIP --> QEC2
            end
        end
        QState -.-> QVPC
        QRelease[(S3 Web Release Storage)]
    end

    subgraph PROD[Independent Production AWS Account]
        PState[(S3 Terraform State)]
        subgraph PVPC[Production VPC]
            subgraph PSubnet[Public Subnet]
                PIP[Elastic IP]
                PEC2[Production EC2 Instance]
                PIP --> PEC2
            end
        end
        PState -.-> PVPC
    end
```

Private application subnets, load balancing and container
orchestration will be addressed during the infrastructure
consolidation and ECS migration activities.

## 11. Terraform State Management

### 11.1. Environment Configuration

The Terraform configuration maintains independent root
modules for QA and Production.

```text
infrastructure/terraform/
├── bootstrap/
├── environments/
│   ├── qa/
│   └── production/
└── modules/
    ├── compute/
    ├── dns/
    ├── networking/
    ├── persistence/
    └── security/
```

Implemented reusable modules were identified for:

- EC2 compute.
- VPC networking.
- Elastic IP allocation.
- Web server security groups.

The DNS and persistence module directories are reserved
for subsequent implementation.

### 11.2. Remote Backend

Both environments use independent Amazon S3 backends.

| Configuration | QA | Production |
|---|---|---|
| Backend type | S3 | S3 |
| State key | stockflow/qa/terraform.tfstate | stockflow/production/terraform.tfstate |
| Region | us-east-1 | us-east-1 |
| Encryption configured | true | true |
| Native state locking configured | true | true |
| State access | Successful | Successful |

The state inventory was retrieved successfully using
`terraform state list`.

No state migration or infrastructure modifications were
performed during the assessment.

### 11.3. Managed Resources

Each environment contains the following resource types
in its Terraform state:

| Resource | Quantity per environment |
|---|---:|
| VPC | 1 |
| Public subnet | 1 |
| Internet gateway | 1 |
| Route table | 1 |
| Route table association | 1 |
| EC2 instance | 1 |
| Elastic IP | 1 |
| Elastic IP association | 1 |
| Security group | 1 |
| Security group ingress rules | 2 |
| Security group egress rule | 1 |
| Total | 12 |

A combined total of 24 resource instances was identified
across both Terraform states.

This inventory represents state-managed resources and
does not constitute a complete infrastructure drift assessment.

### 11.4. Configuration Validation

Terraform configuration validation completed successfully
for both QA and Production.

The recursive Terraform formatting check reported no
files requiring formatting changes.

Remote state access was verified independently.

Backend retention, bucket versioning and security policies
will receive further assessment under STF-31.

## 12. Security Baseline

The existing repository contains:

- JWT authentication configuration.
- API authorization configuration.
- Tenant-related identity components.
- Internal gRPC authentication components.
- Environment-specific infrastructure configuration.
- Terraform state encryption and locking configuration.

A filename-based inspection did not identify tracked
files matching the selected sensitive file patterns.

This inspection does not replace comprehensive secret
scanning or authorization testing.

Detailed security validation will be performed under STF-26.

## 13. Technical Debt and Follow-Up Activities

| Finding or pending assessment | Priority | Related issue |
|---|---|---|
| Engineering conventions require consolidation | High | STF-28 |
| SOLID, domain boundaries and resilience require detailed validation | High | STF-29 |
| ProductTest.java also exists under the catalog production source directory and requires inspection | Medium | STF-29 |
| Existing quality workflow requires consolidation | High | STF-20 |
| Immutable container artifact lifecycle requires implementation | High | STF-30 |
| Terraform state protection and reusable modules require further consolidation | High | STF-31 |
| Existing EC2 deployment requires controlled ECS migration | High | STF-32 |
| Current remote container inventory remains pending | High | STF-21 / STF-32 |
| Running release provenance remains pending | High | STF-30 / STF-33 |
| Automated release promotion requires implementation | High | STF-33 |
| Authentication and authorization require further validation | High | STF-26 |
| Business automation and data protection require hardening | High | STF-34 |
| Database backup and restoration verification remains pending | High | STF-34 |
| Performance and operational validation require further assessment | High | STF-35 |
| Production release approval remains pending | High | STF-25 |
| Institutional domain and HTTPS validation remains pending | High | STF-24 |

## 14. Mandatory Migration Preconditions

Before introducing infrastructure changes that may affect
the current application or persistent data, the following
conditions must be satisfied:

- Identify the running application release.
- Inventory existing containers and persistent volumes.
- Create protected database backups.
- Validate backup integrity.
- Verify restoration in an isolated environment.
- Protect required automation configuration and persistent data.
- Establish a rollback procedure.
- Preserve the existing deployment until migration validation
  is successful.

These conditions must be satisfied before data-affecting
migration activities under STF-32, regardless of the
implementation order of related work items.

## 15. Assessment Limitations

The current assessment successfully established the repository,
source control, application inventory, AWS infrastructure
and Terraform configuration baseline.

The following items were not revalidated during this assessment:

- Current remote container runtime.
- Current application health and authenticated API responses.
- Exact running release identity.
- Database backup integrity and restoration.
- Production application deployment.

Historical deployment evidence is retained as a reference
but is not presented as a new runtime verification.

No production release tag was introduced because the
approved production release and running artifact provenance
remain pending verification.

The outstanding operational checks have been assigned
to the corresponding follow-up activities.

## 16. Conclusion

StockFlow has an established technical foundation consisting
of two business microservices, an initial web application,
independent persistence designs, communication contracts,
existing automated quality mechanisms and independently
provisioned AWS environments.

Terraform configuration and remote state access were
successfully verified for both environments.

This baseline provides a controlled starting point for
engineering standardization, microservice hardening,
CI/CD consolidation, immutable artifact management,
ECS migration and operational improvements.

The existing application and cloud infrastructure remain
unchanged by this assessment.
