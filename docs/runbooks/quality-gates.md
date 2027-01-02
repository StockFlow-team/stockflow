# StockFlow Quality Gates and Release Governance

## 1. Purpose

StockFlow implements an automated continuous integration pipeline to validate application changes before their promotion to Production.

The quality pipeline runs independently of AWS Academy and does not require cloud deployment credentials.

## 2. Quality Gates

| Gate | Technology | Validation |
|---|---|---|
| Backend Quality | Gradle, JUnit, Testcontainers | Existing backend unit and integration tests executed by the Gradle test task |
| Frontend Quality | ESLint, TypeScript, Vite | Static analysis and production compilation |
| Functional and Authorization | Python, REST, JWT | Authentication, scope enforcement, tenant isolation, idempotency and inventory consistency |
| Observability | Python, Prometheus, Grafana | Metrics of the eight services, alert rules, dashboard queries and no metrics through the web gateway |
| Browser End-to-End | Playwright, Chromium | Complete product registration and inventory management workflow |
| Basic Performance | Grafana k6 | Concurrent read requests, response time and error thresholds |

## 3. Test Environment

Runtime tests execute against an isolated Docker Compose environment on a GitHub-hosted runner.

The environment contains Product Catalog, Inventory Management, independent PostgreSQL databases, the Caddy web gateway, n8n and Mailpit.

It also runs Prometheus and Grafana, as described in the [observability runbook](observability.md).

Temporary database passwords, signing secrets and authorization tokens are generated for each execution.

No production credentials are required.

The environment and its temporary data are removed after execution.

## 4. Performance Acceptance Criteria

- Concurrent virtual users: 5.
- Test duration: 30 seconds.
- HTTP request failure rate: below 1%.
- HTTP response time at the 95th percentile: below 1000 milliseconds.
- Explicit functional checks: 100% successful.

These thresholds establish an initial performance baseline and do not represent production capacity certification.

## 5. Quality Evidence

GitHub Actions provides execution logs and downloadable artifacts:

- Product Catalog test reports.
- Inventory Management test reports.
- Compiled frontend artifacts.
- Functional and authorization report.
- Playwright HTML report.
- k6 performance summary.

Evidence is retained for 14 days.

The StockFlow Release Gate aggregates the required job results and rejects the release when a required job does not succeed.

## 6. Branching and Release Governance

The repository maintains four permanent branches.

- `develop`: development integration.
- `qa`: complete platform validation.
- `qa-release`: cumulative increments selected from QA.
- `main`: approved production releases.

Feature changes must be integrated into develop before promotion to QA.

Only this repository's `qa` (complete) or `qa-release` (incremental) may target `main`.
Follow the [release procedure](../governance/release-governance.md#6-production-promotion) for scope and check requirements.

Production deployment requires instructor approval and the approved merge into main.

## 7. Deployment Strategy

A successful push to `develop` exports the eight images that passed the tests, and the web files. A person publishes them and deploys QA with the [deployment runbook](qa-deployment.md).

QA and Production use independent AWS Academy accounts, settings, secrets and databases. Production receives the same images that QA already runs.

## 8. Current Limitations

- Automated publishing and deployment remain future improvements.
- The performance test is executed against an isolated CI environment rather than the live Production infrastructure.
- Prometheus and Grafana run in CI and in the local stack only. QA does not expose metrics yet.
- The public entry of AWS is tested with simulated providers only. The smoke test checks it after each deployment.

## 9. Release Policy

Only successful test executions may be reported as passed.

Deployment to Production must not occur before the production pull request is approved and merged.

AWS Academy session availability and temporary credentials must be verified before the approved deployment is executed.
