
# StockFlow - Production Approval Policy

## 1. Purpose

This policy establishes the review, validation, and approval procedures required before promoting StockFlow changes to the stable production branch.

Its objective is to maintain production stability, release traceability, architectural consistency, and controlled deployment authorization.

## 2. Branch Responsibilities

| Branch | Responsibility |
| --- | --- |
| `feature/*` | Individual development tasks |
| `fix/*` | Defect corrections |
| `develop` | Development integration |
| `qa` | Complete validated platform |
| `qa-release` | Permanent cumulative selection from QA for instructor review |
| `main` | Stable and approved production releases |

All standard releases must follow the established promotion workflow:

`feature/*` -> `develop` -> `qa` -> `main`

For incremental reviews, use `qa` -> `qa-release` -> `main` under the [release procedure](release-governance.md#6-production-promotion).
Direct development commits to `main` are not permitted under this policy.

## 3. Roles and Responsibilities

### Repository Administrator

The designated repository administrator is responsible for:

- Repository configuration and maintenance.
- Contributor access management.
- Branch protection configuration.
- Pull request and release management.
- CI/CD configuration.
- Preservation of development and release traceability.

### Development Contributors

Development contributors are responsible for:

- Implementing assigned Jira issues.
- Following repository development conventions.
- Executing relevant validations.
- Preparing pull requests.
- Addressing review observations.

### Production Reviewer

The designated professor acts as the production release reviewer.

The production reviewer is responsible for evaluating pull requests targeting `main`, reviewing the associated evidence, and providing explicit approval or requesting changes.

Repository ownership and technical administration remain with the designated organization administrators.

## 4. Release Approval Procedure

1. Development changes are implemented in task-specific branches.
2. Completed changes are integrated into `develop` through pull requests.
3. A promotion pull request from `develop` to `qa` is created.
4. Automated and manual quality assurance validations are completed.
5. Identified defects are corrected and revalidated.
6. Open one production PR at a time from this repository's `qa` (complete) or `qa-release` (incremental) into `main`.
7. The professor is requested as the production reviewer.
8. The reviewer evaluates the implementation and validation evidence.
9. Requested corrections are addressed and revalidated.
10. The reviewer provides explicit approval.
11. The approved pull request is merged according to repository permissions and applicable protection rules.
12. The resulting stable version is recorded in the release history.

Changes introduced after approval must be revalidated and reviewed before merging.

## 5. Production Review Evidence

Each production pull request must provide:

- Relevant Jira issues.
- A summary of included changes.
- QA source SHA, successful QA push run and separate results for the proposed tree.
- For increments, the selected paths, historical exceptions and verified workflow source.
- Integration and quality assurance evidence.
- Relevant security validations.
- Architectural changes, when applicable.
- Release version and known limitations.
- Production reviewer approval.

## 6. Technical Enforcement

Where supported by the repository's GitHub plan, the `main` branch should enforce:

- Pull requests before merging.
- Required approval from the designated production reviewer.
- Successful mandatory status checks.
- Restrictions on direct pushes.
- Revalidation of changes introduced after approval.

The `qa` and `develop` branches should also receive appropriate protection according to their responsibilities.

Until technical enforcement is configured and verified, these requirements remain mandatory documented team procedures.

## 7. Production Deployment

Approval of a production pull request does not automatically constitute authorization to deploy changes to the production environment.

Deployment execution, infrastructure permissions, environment approvals, and rollback procedures will be established during the CI/CD implementation phase.

## 8. Release Traceability

Production releases must remain traceable to:

- Jira issues.
- Source code commits.
- Pull request history.
- Validation results.
- Reviewer approval.
- Release versions.

## 9. Policy Maintenance

This policy must be reviewed when repository governance, deployment procedures, or architectural requirements change.

All modifications to this policy must be documented and reviewed through the established contribution workflow.
