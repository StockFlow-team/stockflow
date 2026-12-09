# StockFlow ECR Publishing Runbook

## 1. Prerequisites

- GitHub CLI.
- AWS CLI.
- Docker Desktop using Linux containers.
- Authorized GitHub repository access.
- Active AWS Academy QA credentials.
- Configured stockflow-qa AWS CLI profile.

## 2. Verify GitHub Authentication

```powershell
gh auth status
```

Authenticate if necessary:

```powershell
gh auth login --hostname github.com --git-protocol https --web
```

## 3. Verify AWS Authentication

```powershell
aws sts get-caller-identity `
    --profile stockflow-qa `
    --region us-east-1
```

Confirm that the authenticated account belongs to QA.

## 4. Identify the Release Commit

```powershell
git switch develop

git pull --ff-only origin develop

$ExpectedCommit = git rev-parse HEAD
```

## 5. Identify the Successful Workflow

```powershell
gh run list `
    --repo StockFlow-team/stockflow `
    --workflow quality-gates.yml `
    --branch develop `
    --event push `
    --commit $ExpectedCommit `
    --limit 5
```

Select the successful workflow associated with
the expected release commit.

Record its database ID as RunId.

## 6. Download the Container Artifact

Open the corresponding GitHub Actions execution.

Download the original ZIP artifact:

stockflow-validated-images-ATTEMPT.zip

Do not extract or modify the archive.

Assign its full local path to the Archive variable.

## 7. Validate the Artifact

From the repository root:

```powershell
& .\infrastructure\scripts\release\Publish-ValidatedImages.ps1 `
    -RunId $RunId `
    -ArchivePath $Archive
```

The default mode performs local verification
without publishing images to AWS.

## 8. Publish Validated Images

```powershell
& .\infrastructure\scripts\release\Publish-ValidatedImages.ps1 `
    -RunId $RunId `
    -ArchivePath $Archive `
    -ExpectedCommit $ExpectedCommit `
    -Publish
```

Publication is restricted to successful develop
push executions.

## 9. Verify ECR Images

```powershell
aws ecr describe-images `
    --repository-name stockflow/product-catalog `
    --profile stockflow-qa `
    --region us-east-1

aws ecr describe-images `
    --repository-name stockflow/inventory-management `
    --profile stockflow-qa `
    --region us-east-1
```

Verify the image tags and registry digests.

Review image vulnerability scanning results.

## 10. Release Manifest

Successful publication generates a JSON release
manifest in:

$HOME/StockFlow-releases

Retain this file as release evidence.

The manifest identifies published images but does
not indicate that deployment has occurred.

## 11. Troubleshooting

### ExpiredToken

Renew the temporary AWS Academy credentials.

### Artifact Digest Mismatch

Download the original artifact from the correct
workflow execution.

Do not bypass integrity verification.

### Existing Immutable Tag

Verify the existing image identity.

Do not delete the tag merely to overwrite it.

### Publication Rejected

Confirm that the workflow originated from a
successful develop push.

### AccessDeniedException

Review the authorized AWS Academy permissions.

## 12. Operational Boundaries

This procedure publishes container images only.

It does not modify EC2 workloads, databases,
ECS services or production infrastructure.
