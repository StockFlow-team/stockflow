# StockFlow Container Release Policy

## 1. Repository Management

Each microservice must maintain an independent
private Amazon ECR repository.

Repository names follow:

stockflow/SERVICE_NAME

## 2. Publication Requirements

Container images must originate from successful
GitHub Actions executions.

All required quality gates must pass.

Formal publication requires a successful develop
push workflow.

Pull request images are not authorized for
formal publication.

## 3. Artifact Integrity

Before publication, the following properties
must be verified:

- GitHub artifact digest.
- Internal SHA-256 checksums.
- Source commit metadata.
- Workflow execution identity.
- Docker image identity.
- Target platform.

Validated images must not be rebuilt before
publication.

## 4. Immutability

Container image tags must be immutable.

Existing tags must not be deleted or overwritten
to replace previously published content.

Registry digests must be recorded for each
published image.

## 5. Security

Temporary authorized AWS credentials must be used.

Credentials must never be committed to Git.

Image scanning results must be reviewed before
deployment authorization.

Critical vulnerabilities must be investigated.

High-severity findings require documented
assessment or remediation.

## 6. Retention

GitHub image export artifacts are retained
for three days.

Published ECR images are initially retained
without automatic tagged-image expiration.

Images required by active releases or rollback
procedures must be preserved.

## 7. Selective Artifact Reuse

Unchanged components may become candidates for
artifact reuse.

Reuse requires verified image digests, compatible
dependencies and integrated quality validation.

Selective execution is not yet enabled.

## 8. Environment Governance

The current publishing mechanism targets QA only.

Production publication requires separate
authorization.

Publishing an image to ECR does not constitute
deployment authorization.

## 9. Release Evidence

Each successful publication must generate a
release manifest identifying the published
images and their source execution.
