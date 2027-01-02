# StockFlow CI/CD Pipeline Architecture

| Property | Value |
|---|---|
| Related issue | STF-20 |
| Date | 2026-12-07 |
| Status | Implemented and remotely validated |
| Platform | GitHub Actions |
| Target environment | QA |

## 1. Purpose

This document describes the StockFlow continuous
integration architecture, automated quality gates,
artifact reuse strategy and execution optimization.

The current implementation establishes the technical
foundation for subsequent continuous delivery and
deployment capabilities.

## 2. Pipeline Triggers

The quality workflow executes on:

- Pull requests targeting develop, qa or main.
- Pushes to develop, qa or main.
- Manual workflow dispatch.

Automatic feature branch push executions have been
removed to reduce redundant validation runs when
a pull request is already open.

Concurrent executions for the same Git reference
are controlled through workflow concurrency.

Obsolete in-progress executions are cancelled.

## 3. Pipeline Architecture

```mermaid
flowchart TD
    PR[Pull Request or Protected Branch Push]

    PR --> Catalog[Product Catalog Build and Tests]
    PR --> Inventory[Inventory Management Build and Tests]
    PR --> Frontend[Frontend Lint Tests and Build]

    Catalog --> CatalogJar[Catalog Executable JAR]
    Inventory --> InventoryJar[Inventory Executable JAR]
    Frontend --> WebArtifact[Compiled Web Artifact]

    CatalogJar --> Runtime
    InventoryJar --> Runtime
    WebArtifact --> Runtime

    subgraph Runtime[Runtime Quality Validation]
        Download[Download Artifacts]
        Integrity[Verify SHA-256 and Source Metadata]
        Docker[Package Container Images]
        Stack[Start Isolated Application Stack]
        Functional[Functional and Authorization Tests]
        E2E[Playwright E2E Tests]
        Load[k6 Performance Validation]

        Download --> Integrity
        Integrity --> Docker
        Docker --> Stack
        Stack --> Functional
        Functional --> E2E
        E2E --> Load
    end

    Catalog --> Gate[StockFlow Release Gate]
    Inventory --> Gate
    Frontend --> Gate
    Runtime --> Gate
```

Backend services and frontend validation execute
in parallel.

The runtime job depends on successful backend and
frontend jobs and reuses their generated artifacts.

## 4. Backend Validation

Each Java microservice retains an independent
Gradle Wrapper and build configuration.

The backend matrix executes:

```bash
bash ./gradlew clean test bootJar --no-daemon
```

The workflow validates the existing unit,
architecture, integration and resilience tests.

Executable Spring Boot JAR artifacts and
test reports are uploaded independently.

## 5. Frontend Validation

Frontend dependencies are installed through the
root npm workspace lockfile.

The workflow executes:

```bash
npm ci
npm run lint
npm run test
npm run build
```

The compiled web application remains available
under apps/web/dist.

Turborepo orchestrates the frontend tasks.

## 6. Artifact Reuse

The runtime job downloads the executable JAR
artifacts and the compiled frontend from the
same workflow execution.

Application source code is not recompiled
during runtime container packaging.

The previous workflow performed six application
build operations across its jobs.

The optimized workflow reduces this to three
application builds, excluding container packaging
and other supporting operations.

## 7. Artifact Integrity and Traceability

Artifacts are associated with:

- Git commit SHA.
- GitHub Actions workflow run ID.
- SHA-256 checksums.

The runtime job verifies source metadata and
file integrity before using downloaded artifacts.

The packaged JAR is also verified inside
each generated Docker image.

The OCI revision label records the source
commit associated with each image.

For pull request events, the recorded Git SHA
may identify the generated merge commit used
for validation.

Checksums provide integrity verification but
do not constitute cryptographic signatures
or independent provenance attestations.

## 8. Container Packaging

The shared CI packaging definition is located at:

`infrastructure/docker/Dockerfile.ci`

It packages existing executable JAR artifacts
using an Eclipse Temurin Java 21 runtime.

Containers run with a non-root user.

The existing service Dockerfiles are preserved
for independent source-based construction.

After a successful push to develop, the runtime job
exports the eight images that passed the tests. See
[Container images](container-artifact-management.md)
for their identity and publication.

## 9. Playwright Optimization

Playwright dependencies are installed from the
independent tests/quality npm lockfile.

Browser preparation uses:

```bash
npx playwright install --with-deps --only-shell chromium
```

This avoids downloading the full Chromium browser
when the existing headless E2E scenarios do not
require it.

The installation and browser preparation steps
are measured independently.

## 10. Caching Strategy

| Component | Strategy |
|---|---|
| Backend | Gradle dependency cache |
| Frontend | npm cache using root lockfile |
| Playwright | npm cache using testing lockfile |
| Turborepo | Local task caching |
| Docker | Existing runner-local layer reuse |

Remote Turborepo caching and dedicated cross-run
Docker caching are deferred.

Their adoption will depend on measured benefits
and future pipeline requirements.

## 11. Quality Gates

The workflow preserves:

- Backend unit and integration testing.
- Automated architecture validation.
- Resilience testing.
- Frontend lint and unit testing.
- Frontend compilation.
- Container execution validation.
- Functional and authorization testing.
- Browser end-to-end testing.
- Basic performance validation through k6.

The StockFlow Release Gate aggregates the required
backend, frontend and runtime job results.

Failed, cancelled or skipped required jobs do not
satisfy the aggregate release validation.

## 12. Security

The quality workflow uses read-only repository
content permissions.

Checkout credential persistence is disabled.

Temporary integration credentials are generated
after tool preparation and artifact packaging.

Test environments are isolated and cleaned up
after execution.

No AWS deployment credentials are introduced.

External actions remain version-tagged.
Full commit-SHA pinning and independent artifact
signing remain future security improvements.

## 13. Performance Benchmark

The following GitHub Actions executions were
used for the initial performance comparison.

| Property | Baseline | Optimized |
|---|---|---|
| Related issue | STF-29 | STF-20 |
| Pull request | 18 | 19 |
| Workflow run number | 16 | 18 |
| Result | Success | Success |

| Metric | Baseline | Optimized |
|---|---:|---:|
| Total duration | 846 s | 218 s |
| Runtime duration | 836 s | 146 s |
| Frontend duration | 22 s | 25 s |
| Release gate duration | 4 s | 2 s |
| Artifacts | 6 | 9 |

Observed total duration reduction:

74.23 percent.

Observed runtime duration reduction:

82.54 percent.

Total elapsed time saved:

628 seconds, equivalent to 10 minutes
and 28 seconds.

All five GitHub Actions job checks passed
during the optimized execution.

These measurements represent individual workflow
executions rather than a statistical benchmark.

Runner availability, network conditions, cache state
and dependency download performance may affect
subsequent execution times.

## 14. Known Limitations

- A person publishes the images and deploys QA with the
  [deployment runbook](../runbooks/qa-deployment.md).
- Artifact metadata does not provide independent
  cryptographic provenance.
- GitHub Actions artifacts have limited retention.
- The isolated integration environment does not
  replace operational QA validation.
- Additional performance measurements are required
  to establish a representative long-term baseline.

## 15. Conclusion

The optimized pipeline preserves the established
quality controls while reducing duplicated
application builds and improving artifact reuse.

It establishes the foundation for immutable
container publishing, controlled release promotion
and subsequent Amazon ECS deployment.
