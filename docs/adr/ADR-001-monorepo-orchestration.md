# ADR-001: Adopt Turborepo and npm Workspaces

| Property | Value |
|---|---|
| Status | Accepted |
| Date | 2026-12-07 |
| Related issue | STF-28 |
| Decision scope | Frontend monorepo orchestration |

## 1. Context

StockFlow uses a monorepo containing independent Java
microservices, client applications, infrastructure
configuration, communication contracts and automated tests.

The initial frontend implementation consisted of an
independent React and TypeScript web application.

The next development milestone requires additional
desktop and mobile client applications.

Maintaining separate frontend implementations without
shared packages would introduce unnecessary duplication,
inconsistent API communication and increased maintenance costs.

The project requires a coordinated monorepo management
strategy while preserving backend service independence.

## 2. Decision

StockFlow adopts npm Workspaces and Turborepo for
frontend dependency management and task orchestration.

The selected implementation includes:

- A root npm package configuration.
- A centralized frontend dependency lockfile.
- Turborepo 2.11.14.
- Root build, lint, test and development commands.
- Local task caching.
- Shared frontend packages.
- Integration with the existing GitHub Actions workflow.

Java microservices retain independent Gradle Wrapper
configurations.

Terraform and independent system-level testing tools
retain their respective execution mechanisms.

GitHub Actions coordinates validation across the
different technology ecosystems.

## 3. Considered Alternatives

### 3.1. Independent Frontend Projects

Maintain separate package installations and build
configurations for each client application.

Advantages:

- Minimal initial configuration.
- Independent dependency management.

Disadvantages:

- Increased code duplication.
- Repeated dependency maintenance.
- Inconsistent client implementations.
- Limited centralized task orchestration.

### 3.2. npm Workspaces Without Turborepo

Use npm Workspaces to manage internal packages.

Advantages:

- Native npm integration.
- Centralized dependency resolution.
- Low configuration complexity.

Disadvantages:

- No equivalent integrated task-result caching.
- Limited task graph orchestration.

### 3.3. Nx

Adopt Nx as the primary monorepo management platform.

Advantages:

- Extensive monorepo capabilities.
- Task graph and dependency management.
- Support for complex project structures.

Disadvantages:

- Additional configuration and adoption effort
  for the current project structure.
- Broader capabilities than immediately required.

### 3.4. Turborepo and npm Workspaces

Combine npm dependency management with Turborepo
task orchestration.

Advantages:

- Incremental adoption.
- Local task caching.
- Internal package dependencies.
- Minimal disruption to the existing React application.
- Compatibility with the planned native client applications.

Disadvantages:

- Primarily oriented toward JavaScript and TypeScript
  workspaces.
- External build systems require explicit integration.
- Global cache dependencies may invalidate more tasks
  than strictly necessary.

## 4. Architecture

```mermaid
flowchart TD
    Repo[StockFlow Monorepo]

    Repo --> Frontend[Turborepo and npm Workspaces]
    Repo --> Backend[Independent Gradle Services]
    Repo --> Infra[Terraform Infrastructure]
    Repo --> Quality[System-Level Quality Tools]

    Frontend --> Web[Web Application]
    Frontend --> Desktop[Desktop Application - Planned]
    Frontend --> Mobile[Mobile Application - Planned]

    Web --> Types[Shared Types]
    Web --> API[Shared API Client]
    Web --> UI[Shared UI Theme]

    Desktop -.-> Types
    Desktop -.-> API
    Desktop -.-> UI

    Mobile -.-> Types
    Mobile -.-> API
    Mobile -.-> UI

    API --> Types

    Backend --> Catalog[Product Catalog]
    Backend --> Inventory[Inventory Management]

    Repo --> CI[GitHub Actions]
    CI -.-> Frontend
    CI -.-> Backend
    CI -.-> Quality
```

Turborepo orchestrates the frontend workspace tasks.

It does not replace Gradle or Terraform.

## 5. Shared Package Strategy

The following internal packages were introduced:

| Package | Responsibility |
|---|---|
| @stockflow/types | Shared TypeScript definitions |
| @stockflow/api-client | Configurable HTTP client and business API operations |
| @stockflow/ui | Shared Material UI theme |

Packages are private and consumed directly from
the monorepo.

The implementation uses source-based internal packages
compiled by the consuming frontend application.

This approach avoids introducing unnecessary independent
library build pipelines at the current project scale.

## 6. Cache Strategy

Turborepo uses local task caching.

Build outputs are stored under each application's
dist directory.

Shared package source files are included in the
global cache dependencies.

Development tasks and current unit test tasks are
configured without caching.

Remote caching is not configured.

## 7. Validation Evidence

The following results were observed during local
implementation validation:

| Validation | Result |
|---|---|
| Workspace dependency resolution | Successful |
| Shared package resolution | Successful |
| Web ESLint | Successful |
| Shared API client unit tests | 8 passed, 0 failed |
| TypeScript and Vite build | Successful |
| Web artifact generation | Successful |
| Local task caching | Successful |

A local build comparison produced the following results:

| Execution | Duration |
|---|---:|
| Forced web build | 2.49 seconds |
| Cached web build | 0.03 seconds |

The observed elapsed time reduction was approximately
98.80 percent.

These measurements represent individual local task
executions and must not be interpreted as a complete
CI/CD performance benchmark.

Remote CI validation remains subject to the pull
request quality checks.

## 8. Consequences

### 8.1. Positive Consequences

- Frontend dependencies are centrally managed.
- Shared code can be reused across client applications.
- Frontend tasks can be executed from the repository root.
- Repeated builds can reuse cached task results.
- Existing web functionality retains its source interfaces.
- Backend service build independence is preserved.

### 8.2. Trade-offs

- Root workspace changes may affect multiple packages.
- Shared code requires coordinated compatibility management.
- Global cache dependencies favor simplicity over
  fine-grained cache invalidation.
- Java and infrastructure tasks remain independently managed.

## 9. Limitations and Follow-Up

The following activities remain outside the current
implementation scope:

- Electron desktop application implementation.
- Capacitor Android application implementation.
- Platform-specific secure session management.
- Native client integration with the QA HTTPS endpoint.
- Remote Turborepo cache configuration.
- Direct Gradle task orchestration through Turborepo.
- Fine-grained shared package quality configurations.
- Immutable release artifact publishing.

These capabilities will be evaluated or implemented
through subsequent development work items.

## 10. Conclusion

Turborepo and npm Workspaces provide a practical
orchestration foundation for the StockFlow frontend
monorepo.

The decision supports the planned multi-platform client
architecture while preserving independent backend
services and infrastructure management.

The selected solution balances maintainability,
development efficiency and incremental adoption.
