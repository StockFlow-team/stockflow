# StockFlow Engineering Standards

| Property | Value |
|---|---|
| Project | StockFlow |
| Related issue | STF-28 |
| Status | Active |
| Scope | Repository-wide |
| Development target | QA |

## 1. Purpose

This document establishes the engineering conventions used
throughout the StockFlow project.

Its objectives are to maintain consistency, improve
maintainability, support independent service development
and provide a scalable foundation for distributed applications.

## 2. Repository Organization

StockFlow follows a monorepo strategy.

```text
stockflow/
├── .github/
│   └── workflows/
├── apps/
│   ├── web/
│   ├── desktop/
│   └── mobile/
├── packages/
│   ├── api-client/
│   ├── types/
│   └── ui/
├── services/
│   ├── product-catalog/
│   └── inventory-management/
├── contracts/
├── infrastructure/
├── automation/
├── tests/
├── docs/
├── package.json
├── package-lock.json
└── turbo.json
```

Each directory has a defined responsibility.

| Directory | Responsibility |
|---|---|
| apps | Client applications |
| packages | Shared frontend libraries |
| services | Independent business microservices |
| contracts | Communication contracts |
| infrastructure | Infrastructure and deployment configuration |
| automation | Business automation workflows |
| tests | System-level quality validation |
| docs | Technical and operational documentation |

## 3. Source Control

### 3.1. Branching Strategy

| Branch | Responsibility |
|---|---|
| develop | Development integration |
| qa | Quality assurance and release validation |
| main | Approved production releases |
| feature/STF-* | Independent development activities |

Development must be performed in dedicated feature branches.

Historical feature branches are retained.

Changes must be integrated through pull requests.

### 3.2. Branch Naming

Feature branches must follow this convention:

```text
feature/STF-XX-short-description
```

Example:

```text
feature/STF-28-monorepo-standards
```

### 3.3. Commit Convention

StockFlow uses Conventional Commits.

```text
type(scope): description (STF-XX)
```

Supported commit types include:

| Type | Purpose |
|---|---|
| feat | New functionality |
| fix | Defect correction |
| refactor | Internal code restructuring |
| test | Test implementation |
| docs | Documentation |
| build | Build and dependency configuration |
| ci | Continuous integration configuration |
| chore | Maintenance activities |
| perf | Performance improvements |
| style | Formatting changes |

Commits should be focused, descriptive and traceable
to the corresponding Jira work item.

### 3.4. Pull Requests

Each pull request should contain:

- Related Jira work item.
- Summary of the implementation.
- Description of relevant changes.
- Validation evidence.
- Known limitations and risks.
- Deployment or infrastructure impact, when applicable.

Required quality checks must pass before integration.

## 4. Backend Engineering

### 4.1. Technology Foundation

Backend services use:

- Java 21.
- Spring Boot.
- Gradle with Kotlin DSL.
- Independent Gradle Wrappers.
- Docker-based packaging.

### 4.2. Architecture

Business services should follow Domain-Driven Design
and hexagonal architecture principles.

The expected package structure is:

```text
service/
└── src/main/java/com/stockflow/
    └── context/
        ├── domain/
        ├── application/
        │   ├── port/in/
        │   ├── port/out/
        │   └── service/
        ├── adapter/
        │   ├── in/
        │   └── out/
        └── configuration/
```

The domain layer should remain independent of
framework-specific and infrastructure concerns.

Application services coordinate business use cases.

Adapters implement external communication and
persistence responsibilities.

### 4.3. Service Independence

Each business microservice must retain:

- An independent build configuration.
- An independently deployable artifact.
- Explicit communication contracts.
- Ownership of its persistent data.
- Independent configuration and testing capabilities.

Services must not directly access databases owned
by other services.

### 4.4. Java Conventions

- Classes use PascalCase.
- Methods and variables use camelCase.
- Constants use UPPER_SNAKE_CASE.
- Package names use lowercase characters.
- Production and test source directories remain separate.
- Exceptions must communicate meaningful failure conditions.
- Sensitive information must not be included in application logs.

Detailed architecture and static quality enforcement
will be consolidated in the corresponding backend work items.

### 4.5. Backend Commands

Execute the Gradle Wrapper from the relevant service directory.

Windows:

```powershell
.\gradlew.bat test
.\gradlew.bat build
```

Linux:

```bash
./gradlew test
./gradlew build
```

Integration tests may require a running Docker engine
or additional service-specific prerequisites.

## 5. Frontend Engineering

### 5.1. Technology Foundation

Frontend development uses:

- React.
- TypeScript.
- Vite.
- Material UI.
- npm Workspaces.
- Turborepo.

The planned native client applications use:

- Electron for Windows desktop applications.
- Capacitor for Android mobile applications.

### 5.2. Workspace Configuration

The repository root maintains:

- package.json
- package-lock.json
- turbo.json

The root lockfile is the dependency resolution reference
for frontend applications and shared packages.

Workspace applications must not introduce independent
lockfiles unless explicitly justified.

Independent tooling projects outside the workspace,
such as tests/quality, may retain their own lockfiles.

### 5.3. Shared Packages

| Package | Responsibility |
|---|---|
| @stockflow/types | Shared TypeScript definitions |
| @stockflow/api-client | HTTP communication and business API operations |
| @stockflow/ui | Shared Material UI theme and future reusable components |

Shared packages must not depend on specific client
applications.

Platform-specific behavior must remain within the
corresponding application.

### 5.4. API Communication

Client applications communicate with backend services
through the established API entry point.

The shared API client supports:

- Relative API URLs for the web application.
- Configurable HTTPS origins for native clients.
- JWT authorization headers.
- HTTP error mapping.
- JSON request and response processing.
- Existing product and inventory operations.

Client applications must not access backend databases
directly.

Native application integration requires valid HTTPS,
appropriate CORS configuration and secure session management.

### 5.5. TypeScript Conventions

- Use explicit types for public contracts.
- Avoid unnecessary use of any.
- Use meaningful names for functions and variables.
- Separate API communication from presentation logic.
- Reuse existing shared packages instead of duplicating code.
- Validate unexpected external response structures.
- Never embed credentials in frontend source code.

### 5.6. Root Development Commands

Execute the following commands from the repository root.

```powershell
npm ci
npm run lint
npm run test
npm run build
```

Start the web development server:

```powershell
npm run dev -- --filter=web
```

Force a build without restoring cached results:

```powershell
npm run build -- --force
```

### 5.7. Task Caching

Turborepo provides local task caching.

Shared package source files participate in the global
cache hash.

Persistent development tasks and the current unit
test tasks are not cached.

Remote caching is not configured at this stage.

## 6. Quality Assurance

StockFlow maintains multiple quality validation layers.

| Validation | Mechanism |
|---|---|
| Backend unit tests | Gradle-based tests |
| Backend integration tests | Existing integration test suites |
| Web static analysis | ESLint |
| TypeScript compilation | TypeScript compiler |
| Shared API client tests | Node.js Test Runner |
| Functional and authorization tests | Python test scripts |
| Browser end-to-end tests | Playwright |
| Performance testing | Grafana k6 |

The current shared packages are consumed and compiled
through the web application.

Independent lint and type-check configurations for
each shared package may be introduced as the workspace grows.

The existence of a test suite does not imply that all
functional requirements or security properties have been verified.

## 7. Continuous Integration

GitHub Actions coordinates backend and frontend
quality validation.

The existing quality workflow must:

- Install frontend dependencies from the root lockfile.
- Execute frontend lint tasks.
- Execute shared frontend unit tests.
- Build the frontend through Turborepo.
- Preserve the web deployment artifact location.
- Maintain backend and runtime validation jobs.

The web build output remains available at:

```text
apps/web/dist/
```

Further CI/CD optimization and immutable artifact
promotion are addressed in dedicated work items.

## 8. Infrastructure Standards

Infrastructure configuration must be version-controlled
using Terraform.

QA and Production maintain independent configurations,
AWS accounts and Terraform states.

Generated plans, local state files, credentials and
environment-specific secrets must not be committed.

Infrastructure changes must be reviewed and validated
before deployment.

## 9. Security Standards

- Never commit access tokens or credentials.
- Never expose private cryptographic keys.
- Never include real JWT values in tests.
- Use protected environment configuration.
- Use HTTPS for remote authenticated communication.
- Maintain service-level authorization.
- Preserve tenant isolation.
- Apply least-privilege access principles.
- Keep persistent data protected during migrations.

Detailed security controls will be implemented and
validated through the corresponding security work items.

## 10. Documentation Standards

Technical documentation must be written in English.

Markdown is the default documentation format.

Mermaid is preferred for version-controlled diagrams.

Significant technical decisions should be recorded
using Architecture Decision Records.

Documentation must distinguish verified implementation,
planned functionality and known limitations.

## 11. Definition of Done

A development activity is considered complete when:

- Its acceptance criteria are satisfied.
- Relevant tests and quality checks pass.
- Existing functionality is preserved.
- Relevant documentation is updated.
- Changes are recorded using Conventional Commits.
- A pull request is successfully integrated into develop.
- The corresponding Jira work item contains validation evidence.

Deployment-specific acceptance criteria must be satisfied
within their corresponding environment and work item.

## 12. Continuous Improvement

These standards will evolve with the StockFlow architecture.

New tools and conventions should be introduced when they
provide measurable engineering or operational value.

Unnecessary complexity and duplicated tooling should
be avoided.
