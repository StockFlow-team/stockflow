# Container images

GitHub Actions builds and tests the image of each service once. The same bytes then go to QA and to
Production. Nothing is built again after the tests.

```mermaid
flowchart LR
    source["Push to develop"] --> ci["Quality Gates"]
    ci -->|"images that passed"| artifact["Artifact, 3 days"]
    artifact -->|publish.py| qa["ECR in QA"]
    qa -->|"publish.py, same digests"| production["ECR in Production"]
    qa --> terraform["Terraform: one digest per service"]
```

## Identity

The tag of an image is `src-` and a hash of the files that affect it:

- The production source and the build files of the service.
- The shared contracts that its build reads.
- The common part of [Dockerfile.ci](../../infrastructure/docker/Dockerfile.ci) and the stage of the service.

Tests, documentation, local scripts and local Dockerfiles do not count. The hash uses the objects of the commit, so
Windows and Linux give the same one. See it with `python infrastructure/scripts/deploy/image_hash.py`.

A service with the same tag keeps its published image and its digest, and Terraform does not touch it. The label
`org.opencontainers.image.revision` of an image has the commit that first built it.

The repositories are private and immutable. They keep every published image, and remove only untagged uploads after 30 days.

## The artifact

After a successful push to `develop`, the runtime job exports `stockflow-validated-images-<attempt>`:

| File | Content |
| --- | --- |
| `stockflow-images.tar` | The eight images that the tests used, with their common layers once |
| `images.tsv` | Service, image, image ID, platform and tag |
| `build-source.txt` | Commit, run, attempt, event, branch and repository |
| `SHA256SUMS` | Checksums of the other three |

## Checks before publishing

[publish.py](../../infrastructure/scripts/deploy/publish.py) stops if one of these fails:

- The run is a successful Quality Gates run of a push to `develop`, and its release gate passed.
- The artifact has the digest that GitHub recorded, and its files have their checksums.
- The metadata, the tags and the label of each image belong to that commit.
- Each image is the one that the tests used, for linux/amd64.
- ECR returns the same digest as the tested image.
- The scan has no critical vulnerability, or a person accepted it after an investigation.

It reads the archive directly and uses the ECR API, so it does not need Docker.

See [the deployment runbook](../runbooks/qa-deployment.md), [the release policy](../governance/container-release-policy.md)
and [ADR-008](../adr/ADR-008-one-platform-definition.md).
