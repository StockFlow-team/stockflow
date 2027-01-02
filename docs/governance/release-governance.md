# StockFlow Release Governance

| Property | Value |
|---|---|
| Related issue | STF-20 |
| Status | Active engineering policy |

## 1. Purpose

This document establishes controlled integration,
validation and release promotion policies
for the StockFlow project.

## 2. Branch Responsibilities

| Branch | Responsibility |
|---|---|
| feature/STF-* | Independent development |
| develop | Validated development integration |
| qa | Complete validated platform |
| qa-release | Permanent cumulative production candidate selected from QA |
| main | Authorized production releases |

Retain all historical branches.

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

The complete platform requires successful backend, frontend and runtime jobs.
Incremental candidates must also pass every check applicable to their own scope.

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

Only two branches in this repository may target `main`. Use `qa` for the complete
platform with the full pipeline. Use the permanent `qa-release` branch for small,
cumulative reviews while `qa` retains the complete validated platform.

1. Start `qa-release` at `main` once. Select one coherent scope with its dependencies
   and existing tests. Prefer current QA blobs. Record the source commit for any
   historical exception and prove it is an ancestor of QA.
2. Review the scope and gate through `develop` then `qa` first. Pin the successful
   QA push SHA in a `QA-Source` trailer on the candidate tip. Link that run in the PR.
   Confirm that the PR's workflow matches the reviewed QA version before approval.
3. Open one production PR at a time. Freeze its scope during review. Require the
   protected gate, resolved conversations and explicit instructor approval of the
   latest changes under the [approval policy](production-approval-policy.md).
4. Use a merge commit. After approval and merge, fetch without pruning, fast-forward
   `qa-release` to `origin/main` and push that fast-forward to `qa-release`. Retain
   the branch. Never force-push or reduce QA. Source approval grants no AWS deployment permission.

### Foundation gate

QA stores the inactive template `.github/production/foundation.yml`. Copy it unchanged
to `.github/workflows/quality-gates.yml` on the foundation branch. This gives the PR
one StockFlow Release Gate even though the initial main tree has no workflow.
The verifier runs from the QA checkout with read-only access. It checks the source
branch, base, pinned QA push and required jobs, then compares every candidate path,
mode and blob with its approved origin. The original README stays on main and two
empty service directories come from PR #1. All remaining additions come from QA.

No application or Terraform code is in this increment. Report foundation checks
separately from full QA evidence. Before expanding the scope, review the updated
file selection and enable the applicable existing component checks through QA.
The foundation gate rejects every other scope.

## 7. Branch Protection Policy

The intended enforcement includes:

- Pull request-based integration.
- Up-to-date branches and the required StockFlow Release Gate.
- Instructor approval, dismissal of stale reviews and approval of the latest push.
- Resolved review conversations and administrator enforcement.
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

Retention depends on the workflow and artifact type.

They are validation artifacts, not a permanent
production artifact registry.

## 9. Release Versioning

Formal releases should follow Semantic Versioning.

A release version must identify its corresponding
source commit and validated artifacts.

Version numbers must not be reassigned
to different released content.

## 10. Failure and Rollback Policy

Failed quality validations must be investigated.

Required checks must not be disabled to
obtain a successful integration result.

Failed deployment candidates must not replace
a previously validated release.

A rollback deploys the digests of an earlier run again,
as the [QA runbook](../runbooks/qa-deployment.md#roll-back)
describes.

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
