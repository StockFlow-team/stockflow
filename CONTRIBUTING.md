
# Contributing to StockFlow

## 1. Purpose

This document establishes the development standards and contribution procedures for StockFlow.

All contributors are expected to follow these guidelines to maintain code quality, architectural consistency, security, and traceability.

## 2. Development Workflow

StockFlow follows a controlled feature-branch workflow.

1. Create or select an existing Jira issue.
2. Update the issue status to In Progress.
3. Synchronize the local `develop` branch.
4. Create a task-specific branch from `develop`.
5. Implement the associated changes.
6. Execute relevant tests and validations.
7. Commit changes using Conventional Commits.
8. Push the implementation branch to GitHub.
9. Open a pull request targeting `develop`.
10. Address review observations and validation failures.
11. Merge the approved changes.
12. Complete the Jira issue after verifying its acceptance criteria.

## 3. Branching Strategy

| Branch | Responsibility |
| --- | --- |
| `main` | Stable and approved production releases |
| `qa` | Complete validated platform |
| `qa-release` | Permanent cumulative branch for reviewed selections from QA |
| `develop` | Integration of completed development work |
| `feature/*` | Task-specific implementation |
| `fix/*` | Defect corrections |

The standard promotion workflow is:

`feature/*` -> `develop` -> `qa` -> `main`

Contributors must not commit development changes directly to permanent branches.

## 4. Branch Naming Convention

Use the following naming format:

- `feature/STF-XXX-short-description`
- `fix/STF-XXX-short-description`

Examples:

- `feature/STF-15-initialize-monorepo`
- `feature/STF-16-local-infrastructure`
- `feature/STF-17-product-catalog`
- `feature/STF-18-inventory-management`

Branch names must reference an existing Jira issue and use concise English descriptions.

## 5. Commit Convention

StockFlow adopts the Conventional Commits specification.

Commit messages follow this structure:

    type(scope): short description

An optional body may explain the motivation and technical context of the change.

The corresponding Jira issue must be referenced in the commit message.

### Commit Types

| Type | Purpose |
| --- | --- |
| `feat` | New functionality |
| `fix` | Bug corrections |
| `docs` | Documentation changes |
| `style` | Code formatting |
| `refactor` | Internal code restructuring |
| `perf` | Performance improvements |
| `test` | Automated test changes |
| `build` | Build system and dependency changes |
| `ci` | Continuous integration changes |
| `chore` | Maintenance and repository configuration |
| `revert` | Reversion of previous changes |

### Examples

    chore(repo): initialize monorepo structure (STF-15)

    chore(infra): configure local docker environment (STF-16)

    feat(catalog): implement product registration (STF-17)

    feat(inventory): implement stock movements (STF-18)

    feat(automation): integrate low-stock workflow (STF-19)

    ci(github): configure automated builds (STF-20)

The Jira issue may alternatively be referenced in a commit footer:

    Refs: STF-15

### Commit Guidelines

- Write all commit messages in English.
- Use concise and descriptive summaries.
- Use the imperative mood.
- Reference the corresponding Jira issue.
- Keep commits focused on related changes.
- Document breaking changes when applicable.

Contributors may use the Conventional Commits extension for Visual Studio Code or the repository commit template.

To enable the repository commit template, execute:

    git config --local commit.template .gitmessage

## 6. Build and Dependency Management

All Java Spring Boot microservices use Gradle as their build automation tool.

Each microservice must maintain its own:

- Gradle build configuration.
- Gradle Wrapper.
- Application configuration.
- Dependencies.
- Automated tests.
- Docker build configuration.

The Gradle Wrapper must be committed to the repository.

Generated build artifacts and local Gradle caches must not be committed.

To build an implemented microservice on Windows:

    .\gradlew.bat build

On Linux:

    ./gradlew build

Execute these commands from the corresponding microservice directory.

## 7. Code Formatting

All contributors must respect the repository configuration files:

- `.editorconfig`
- `.gitattributes`
- `.gitignore`

Source code, configuration files, documentation, and comments must be written in English.

## 8. Pull Request Requirements

Every pull request must include:

- A clear summary of the changes.
- The corresponding Jira issue or issues.
- Relevant implementation details.
- Testing and validation evidence.
- Documentation updates, when applicable.
- Architectural implications and known limitations.

Development pull requests target `develop`.

Quality assurance promotion pull requests target `qa`.

Only `qa` (complete) and `qa-release` (incremental) in this repository may target `main`.
Follow the [production promotion procedure](docs/governance/release-governance.md#6-production-promotion).

## 9. Production Approval

The designated professor serves as the production release reviewer.

Explicit approval must be obtained and recorded before merging a production pull request.

Technical enforcement depends on repository permissions, branch protection configuration, and the available GitHub plan.

See:

[Production Approval Policy](docs/governance/production-approval-policy.md)

## 10. Security

Never commit:

- Production credentials.
- Access tokens.
- Private keys.
- Sensitive configuration values.
- Terraform state files.
- Local database contents.

Use environment configuration templates and approved secret management mechanisms.

All service implementations must enforce multi-tenant data isolation and appropriate authorization controls.

## 11. Microservice Independence

Every microservice must own its business logic, persistence resources, and deployment configuration.

Direct access to another microservice's database is not permitted.

Cross-service communication must use explicit APIs, Protocol Buffer contracts, or documented event schemas.

Shared contracts must not introduce shared business logic or persistence ownership.

## 12. Definition of Done

A development task is considered complete when:

- Its acceptance criteria are satisfied.
- Required tests and validations have been completed.
- Relevant documentation has been updated.
- Changes have been reviewed and integrated.
- No sensitive information has been committed.
- The corresponding Jira issue is traceable to the implementation.


## Engineering Standards

All contributions must follow the StockFlow
[Engineering Standards](docs/standards/engineering-standards.md).

Frontend dependencies are managed through npm Workspaces
using the repository root lockfile.

Frontend build, lint and unit test tasks are executed
through Turborepo.

Before submitting frontend changes, contributors should run:

```bash
npm ci
npm run lint
npm run test
npm run build
```

Backend services retain their independent Gradle
build and test procedures.

Generated artifacts, dependency directories, local caches
and sensitive environment configuration must not be committed.

Significant architectural decisions should be recorded
under `docs/adr/`.
