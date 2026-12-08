# StockFlow CI Pipeline Validation Runbook

| Property | Value |
|---|---|
| Related issue | STF-20 |
| Platform | GitHub Actions |
| Scope | Continuous integration validation |

## 1. Purpose

This runbook provides operational instructions
for validating StockFlow pull requests and
investigating CI workflow results.

## 2. Local Preparation

From the repository root, verify the current
branch and working tree.

```powershell
git branch --show-current
git status
```

Frontend validation:

```powershell
npm ci
npm run lint
npm run test
npm run build
```

Backend validation must be executed from
the corresponding service directory.

```powershell
.\gradlew.bat clean build
```

Integration tests require a running Docker engine.

## 3. Publish Changes

Register changes through Conventional Commits.

Push the corresponding feature branch.

Create or update a pull request targeting develop.

Feature branch pushes without an open pull request
do not automatically trigger the quality workflow.

## 4. Monitor GitHub Actions

Open the StockFlow repository Actions section.

Select the workflow associated with the pull request.

Verify:

- Backend Product Catalog.
- Backend Inventory Management.
- Frontend Lint and Build.
- Runtime Functional, E2E and Load.
- StockFlow Release Gate.

The runtime job starts after successful backend
and frontend validation.

## 5. Artifact Validation

The optimized workflow produces nine artifacts
during a successful execution.

| Artifact | Purpose |
|---|---|
| backend-product-catalog-build | Catalog executable JAR |
| backend-inventory-management-build | Inventory executable JAR |
| backend-product-catalog-reports | Catalog test evidence |
| backend-inventory-management-reports | Inventory test evidence |
| stockflow-web-build | Compiled web application |
| stockflow-web-integrity | Frontend integrity metadata |
| functional-authorization-report | Functional evidence |
| playwright-report | Browser E2E evidence |
| k6-performance-report | Performance evidence |

Verify that artifact integrity checks complete
successfully before runtime testing.

## 6. Troubleshooting

### Backend Failure

Inspect Gradle logs and uploaded test reports.

Identify the failing test or compilation error.

### Frontend Failure

Inspect npm installation, ESLint, unit test
and TypeScript compilation results.

Verify root workspace lockfile consistency.

### Artifact Download Failure

Verify that the corresponding build job
completed successfully.

Check artifact names and retention.

### Checksum Failure

Do not bypass integrity verification.

Investigate artifact content and source metadata.

### Container Startup Failure

Inspect Docker Compose status and relevant
container startup errors.

### Playwright Failure

Inspect browser installation logs and E2E reports.

Verify headless Chromium compatibility.

### Performance Failure

Inspect the k6 report and configured thresholds.

Do not reduce thresholds solely to obtain
a successful validation result.

## 7. Workflow Re-execution

Transient infrastructure failures may justify
re-executing a workflow.

Source code defects must be corrected through
a new commit.

GitHub workflow re-execution retains the original
source SHA and Git reference.

Artifact-producing jobs should be revalidated
when investigating artifact consistency problems.

## 8. Performance Reference

Initial benchmark:

- Previous workflow: 14 minutes and 6 seconds.
- Optimized workflow: 3 minutes and 38 seconds.
- Observed reduction: 74.23 percent.

Execution durations may vary between runs.

## 9. Integration

Once the acceptance criteria are satisfied,
the latest pull request checks must pass.

Integrate the pull request into develop.

Retain the historical feature branch.

Synchronize the local repository.

Do not promote to QA or Production outside
the corresponding release procedure.
