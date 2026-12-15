# Extend the existing QA deployment (STF-41)

Use Windows PowerShell 5.1 on a clean checkout of the reviewed **develop push** containing these changes. Keep the historical QA branch frozen. The publisher checks the Quality Gates run, including both new backends and the runtime export. Retain the release evidence outside Git. Confirm the Academy balance, lab time and approval before any provision or publication.

## 1. Registry plan

Use the existing STF-32 QA backend, web recovery inputs and Python environment. The plan script checks the account, backs up the versioned state, then initializes a separate Terraform data directory with locked providers. It overlays only the STF-41 inputs. Keep the baseline and overlay together for future plans.

```powershell
Set-Location C:\GitHub\stockflow
$ErrorActionPreference = 'Stop'
$tf = (Resolve-Path .\infrastructure\scripts\terraform).Path
$release = (Resolve-Path .\infrastructure\scripts\release).Path
$root = (Resolve-Path .\infrastructure\terraform\environments\qa).Path
$repo = 'StockFlow-team/stockflow'
$commit = git rev-parse HEAD
gh run list --repo $repo --workflow quality-gates.yml --branch develop --event push --commit $commit --json databaseId,attempt,headSha,status,conclusion
$review = & "$tf\New-ExtendedQaPlan.ps1" -Registry
$review | Format-List
```

Expect two immutable private repos, two untagged-only retention policies and three expanded ECR output maps. Keep all tagged rollback images. Review and apply **only this saved plan** using section 2 before publishing.

## 2. Review gate for each plan

Inspect the plan output and complete drift locally. Check the source revision, backup, policy expressions, initializers and costs. Never paste state, raw plan JSON or secret values. Use the independently reviewed SHA-256 for the selected phase. Any drift requires separate review of that exact fingerprint. Stop on unexpected changes, replacements, failed validation or a stale plan.

```powershell
$hash = Read-Host 'Reviewed SHA-256 of this plan'
$check = @{
    PlanPath = $review.Plan
    QaExtended = $review.Phase
    ExtendedBaselineCount = $review.BaselineCount
    ReviewedExtendedPlanSha256 = $hash
}
# Only after independent review of observed drift, add $check.ReviewedDriftSha256.
$env:TF_DATA_DIR = $review.DataDirectory
Push-Location $root
try {
    & "$tf\Test-PreservationPlan.ps1" @check
    if ($LASTEXITCODE) { throw 'Preservation rejected' }
} finally {
    Pop-Location
    Remove-Item Env:TF_DATA_DIR
}
```

Run the following **separately after explicit approval** of this plan and its budget. Keep state locking enabled. Stop on failure and reconcile partial state before planning again.

```powershell
$env:TF_DATA_DIR = $review.DataDirectory
try {
    if ((git rev-parse HEAD) -cne $review.Commit -or (git --no-optional-locks status --porcelain) -or
        (Get-FileHash -LiteralPath $review.Plan).Hash -ne $hash) { throw 'Release changed' }
    terraform "-chdir=$root" apply "-lock-timeout=60s" $review.Plan
    if ($LASTEXITCODE) { throw 'Inspect partial state' }
} finally { Remove-Item Env:TF_DATA_DIR }
```

## 3. Validated images

Select the successful run and attempt from section 1. Within three days, download both original ZIPs from its Actions page into Downloads. Keep the archives unchanged. Docker must support single-platform push to bind each immutable tag directly to its executable manifest.

```powershell
$runId = Read-Host 'Successful develop push run ID'
$attempt = [int](Read-Host 'Successful attempt')
$names = 'identity','expiration'
foreach ($name in $names) {
    $zip = "$HOME\Downloads\stockflow-$name-image-$attempt.zip"
    & "$release\Publish-ValidatedImages.ps1" -ImageSet $name -RunId $runId -ExpectedCommit $commit -ArchivePath $zip
}
```

After both validations and publication approval, publish and review each scan by digest.

```powershell
foreach ($name in $names) {
    $zip = "$HOME\Downloads\stockflow-$name-image-$attempt.zip"
    & "$release\Publish-ValidatedImages.ps1" -ImageSet $name -RunId $runId -ExpectedCommit $commit -ArchivePath $zip -Publish
}
foreach ($name in $names) {
    $manifest = Get-Content "$HOME\StockFlow-releases\release-$name-$runId-a$attempt.json" -Raw | ConvertFrom-Json
    $service = "$name-management"
    $digest = $manifest.services.$service.digest
    "$service $digest"
    aws ecr describe-image-scan-findings --registry-id 020096734544 --repository-name "stockflow/$service" --image-id "imageDigest=$digest" --profile stockflow-qa --region us-east-1 --no-cli-pager
    if ($LASTEXITCODE) { throw 'Check scan availability' }
}
```

## 4. Services plan

Require completed scans, investigation and resolution of critical findings, and documented assessment or remediation of high findings. Confirm both digest approvals and permission for LabRole as execution role only. The services receive no task role. ECS injects the existing Catalog JWT secret into the QA realm. No manual key retrieval is required.

```powershell
$review = & "$tf\New-ExtendedQaPlan.ps1" -RunId $runId -Attempt $attempt -ExpectedCommit $commit -ApproveExecutionRole -ApproveReviewedImages
$review | Format-List
```

Repeat section 2 for this new plan. Expect only policy updates on the four shared endpoints and additions for Identity and Expiration. Keep both existing ECS services, databases, task definitions, gRPC routing, API, ALB and S3 intact. Check new secret and log ARNs resolved during apply. Each private one-off task provisions PostgreSQL roles and runs Flyway over verified TLS before ECS starts the service. Check both exit codes and task cleanup. Plan certificate renewal before the 90-day QA certificates expire.

## 5. Web last

After both services stabilize, verify the new HTTPS API routes and authenticated Catalog validation from Expiration. Use the same run for the web build. The public origin and native client settings stay unchanged. The ALB receives private HTTP from the VPC Link and forwards HTTPS to targets without validating their certificates.

```powershell
$web = "$HOME\StockFlow-releases\web-$runId-a$attempt"
gh run download $runId --repo $repo --name stockflow-web-build --dir "$web\site"
if ($LASTEXITCODE) { throw 'Web download failed' }
gh run download $runId --repo $repo --name stockflow-web-integrity --dir "$web\integrity"
if ($LASTEXITCODE) { throw 'Web metadata download failed' }
$site = @{ RunId = $runId; ExpectedCommit = $commit; SitePath = "$web\site"; IntegrityPath = "$web\integrity" }
& "$release\Publish-QaWeb.ps1" @site
```

Only after web publication approval, run the final command. It checks all four services and both new digests before uploading assets and switching the HTML entry point.

```powershell
& "$release\Publish-QaWeb.ps1" @site -Publish -RequireExtendedServices -UpdateEntryPoints -ApiId dr9gmbwtal -BucketName stockflow-qa-web-b28d3122d5824b5837f3c1b043
```
