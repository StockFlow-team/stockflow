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
- Image identity and source hash.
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

Critical vulnerabilities must be investigated. The
publication stops until a person accepts them.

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

A hash of the source identifies each image. A service
whose source did not change keeps its published image.

All the services are still tested together in every run.

## 8. Environment Governance

Images from GitHub are published only to QA.

Production copies the same digests from QA. It requires
the production approval first.

Publishing an image to ECR does not constitute
deployment authorization.

## 9. Release Evidence

The evidence of a release is its GitHub run, the source
tag and digest in ECR, and the Terraform output
`services` with the deployed digests.
