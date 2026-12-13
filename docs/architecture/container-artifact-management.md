# StockFlow Container Artifact Management

| Property | Value |
|---|---|
| Related issue | STF-30 |
| Environment | QA |
| Registry | Amazon ECR |
| Region | us-east-1 |
| Platform | linux/amd64 |

## 1. Objective

Establish a secure, immutable and traceable container
artifact management strategy for StockFlow.

The implementation preserves container images validated
by continuous integration without rebuilding them before
registry publication.

## 2. Architecture

```mermaid
flowchart TD
    A[GitHub Repository] --> B[GitHub Actions]
    B --> C[Build and Automated Tests]
    C --> D[Container Packaging]
    D --> E[Runtime Quality Gates]
    E --> F[Validated Image Export]
    F --> G[StockFlow Release Gate]
    G --> H[Artifact Verification]
    H --> I[Amazon ECR]
    I --> J[Release Manifest]
    J -.-> K[Future Amazon ECS Deployment]
```

GitHub Actions builds and validates the applications.
Amazon ECR stores the resulting container images.
Amazon ECS will execute these images in a subsequent
implementation phase.

## 3. Container Repositories

| Repository | Mutability | Encryption |
|---|---|---|
| stockflow/product-catalog | IMMUTABLE | AES256 |
| stockflow/inventory-management | IMMUTABLE | AES256 |

Both repositories are private and belong to the QA
AWS account.

Basic image scanning is configured. Effective scanning
frequency and vulnerability findings must be verified.

## 4. Artifact Export

Validated container images are exported using Docker
image save after successful runtime quality validation.

The exported artifact contains:

- stockflow-images.tar.gz
- images.tsv
- build-source.txt
- SHA256SUMS

The artifact is retained in GitHub Actions for three days.

## 5. Image Identification

Each image is associated with:

- Source commit SHA.
- GitHub Actions workflow run ID.
- Workflow execution attempt.
- Docker image ID.
- Target platform.
- Immutable image tag.
- Registry image digest after publication.

Image tags follow this format:

sha-COMMIT-run-RUN_ID-aATTEMPT

## 6. Publishing Tool

The publication mechanism is implemented in:

`infrastructure/scripts/release/Publish-ValidatedImages.ps1`

The tool verifies artifact integrity, workflow results,
image identity and source metadata.

Formal publication is restricted to successful develop
push executions.

Pull request images are restricted to local validation.

## 7. Selective Build Foundation

Component impact assessment is implemented in:

`infrastructure/scripts/ci/Get-AffectedComponents.ps1`

The script identifies potentially affected components
by comparing Git commits.

The current implementation operates in REPORT_ONLY mode.

All existing CI quality gates remain enabled.

## 8. Validation Results

| Validation | Result |
|---|---|
| Pull request | #20 |
| Workflow run number | 21 |
| Workflow run ID | 47975389292 |
| Quality checks | 5/5 passed |
| Component impact tests | 7/7 passed |
| Generated artifacts | 10 |
| Archive size | 201251891 bytes |
| Archive integrity | Passed |
| Container identity verification | Passed |
| Pull request publication rejection | Passed |

## 9. Pipeline Performance

| Implementation | Duration |
|---|---:|
| STF-29 | 14m 06s |
| STF-20 | 3m 38s |
| STF-30 | 3m 56s |

The observed execution duration remains approximately
72.10 percent below the original STF-29 execution.

These results represent individual workflow executions
and may vary according to runner and network conditions.

## 10. Current Limitations

- Registry publication requires operational validation.
- Vulnerability findings require review.
- Automated selective builds are not enabled.
- Artifact signing and independent provenance
  attestations are not implemented.
- Amazon ECS deployment remains pending.
- Continuous deployment remains pending.

## 11. Conclusion

The implementation establishes the foundation for
immutable container publishing and digest-based
deployment while preserving existing quality controls.
