# ADR-004: Immutable Container Artifacts

| Property | Value |
|---|---|
| Status | Accepted. [ADR-008](ADR-008-one-platform-definition.md) replaces its tags and its publishing tool |
| Related issue | STF-30 |
| Decision scope | Container artifact management |

## 1. Context

StockFlow requires validated and traceable container
images for future cloud deployments.

Rebuilding container images after automated testing
may introduce differences between validated and
deployed application artifacts.

## 2. Decision

StockFlow adopts a Build Once, Deploy Many strategy.

Container images validated by GitHub Actions are
exported, verified and published to Amazon ECR
without rebuilding their application content.

Each microservice owns an independent private
ECR repository with immutable image tags.

Future deployment definitions will reference
container images through registry digests.

## 3. Considered Alternatives

### Rebuild Before Deployment

This approach is simple but may introduce differences
between tested and deployed images.

Rejected due to reduced artifact consistency.

### Direct Automated ECR Publishing

This approach provides greater automation but requires
authorized AWS identity federation or equivalent
authentication capabilities.

Deferred until AWS Academy permissions are evaluated.

### Controlled Artifact Publication

Validated images are exported from GitHub Actions and
published through an authorized local publishing tool.

Selected for the current AWS Academy environment.

## 4. Benefits

- Improved artifact consistency.
- Reduced unnecessary compilation.
- Immutable image versioning.
- Improved release traceability.
- Support for digest-based deployments.
- Foundation for selective artifact reuse.

## 5. Trade-Offs

- Additional artifact storage and transfer.
- Temporary operator participation.
- Limited GitHub artifact retention.
- Additional integrity verification requirements.

## 6. Follow-Up

- Consolidate ECR resources into Terraform.
- Implement Amazon ECS workloads.
- Automate authorized image publication.
- Implement continuous deployment.
- Enable safe selective builds and deployments.
