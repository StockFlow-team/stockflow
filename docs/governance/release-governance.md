# StockFlow Release Governance

| Property | Value |
|---|---|
| Related issue | STF-20 |
| Status | Active engineering policy |
| Current milestone target | QA |

## 1. Purpose

This document establishes controlled integration,
validation and release promotion policies
for the StockFlow project.

## 2. Branch Responsibilities

| Branch | Responsibility |
|---|---|
| feature/STF-* | Independent development |
| develop | Validated development integration |
| qa | Integrated quality assurance releases |
| main | Authorized production releases |

Historical feature branches are retained.

Direct development on integration and production
branches must be avoided.

Changes are integrated through pull requests.

## 3. Integration Requirements

Before integrating a feature branch into develop:

- Acceptance criteria must be satisfied.
- Relevant documentation must be updated.
- Conventional Commits must be used.
- Required quality checks must pass.
- Known limitations must be documented.
- Merge conflicts must be resolved.

## 4. Quality Gate Policy

The StockFlow Release Gate is the aggregate
quality validation control.

Backend, frontend and runtime jobs must
complete successfully.

A failed, cancelled or skipped required job
must prevent successful release validation.

Passing CI does not automatically authorize
a production deployment.

## 5. QA Promotion

QA promotions must originate from an integrated
and validated development version.

The release must identify its source commit
and corresponding build artifacts.

Required quality checks must pass before
promotion.

QA operational validation is performed through
the corresponding deployment work items.

## 6. Production Promotion

Production promotions must originate from qa.

Production requires the designated professor
approval according to the established project
governance policy.

Existing main branch protection must be preserved.

Production remains outside the current
QA-focused development milestone.

## 7. Branch Protection Policy

The intended enforcement includes:

- Pull request-based integration.
- Required StockFlow Release Gate.
- Resolved review conversations.
- Prohibited force pushes.
- Prohibited branch deletion.

Production additionally requires authorized
human approval.

Repository-level enforcement must be verified
against actual GitHub settings and available
administrative capabilities.

Documented policies must not be represented
as automatically enforced unless the
corresponding protection is active.

## 8. Artifact Identification

CI artifacts include:

- Git commit SHA.
- GitHub Actions workflow run ID.
- SHA-256 checksums.
- Application build outputs.

CI artifacts currently have a 14-day
retention period.

They are validation artifacts, not a permanent
production artifact registry.

## 9. Release Versioning

Formal releases should follow Semantic Versioning.

A release version must identify its corresponding
source commit and validated artifacts.

Version numbers must not be reassigned
to different released content.

Immutable container image publishing and digest-based
promotion will be implemented in subsequent work items.

## 10. Failure and Rollback Policy

Failed quality validations must be investigated.

Required checks must not be disabled to
obtain a successful integration result.

Failed deployment candidates must not replace
a previously validated release.

Deployment rollback procedures will be established
with the corresponding AWS deployment architecture.

## 11. Security

- Apply least-privilege workflow permissions.
- Protect access tokens and deployment credentials.
- Separate CI validation from deployment authorization.
- Never commit sensitive environment configuration.
- Preserve tenant isolation and service ownership.
- Review external workflow dependencies.

## 12. Implementation Boundaries

STF-20 establishes continuous integration and
release governance foundations.

STF-30 introduces immutable container publishing.

STF-32 introduces Amazon ECS workload execution.

STF-33 introduces continuous deployment and
immutable release promotion.
