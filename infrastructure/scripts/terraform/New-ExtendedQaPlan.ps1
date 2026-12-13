#requires -Version 5.1
# Owner-operated planning only. Run from a clean Windows PowerShell session.
[CmdletBinding(DefaultParameterSetName = 'Registry')]
param(
    [Parameter(Mandatory, ParameterSetName = 'Registry')]
    [switch]$Registry,

    [Parameter(Mandatory, ParameterSetName = 'Services')]
    [ValidatePattern('^[1-9][0-9]*$')]
    [string]$RunId,
    [Parameter(Mandatory, ParameterSetName = 'Services')]
    [ValidateRange(1, 2147483647)]
    [int]$Attempt,
    [Parameter(Mandatory, ParameterSetName = 'Services')]
    [ValidatePattern('^[a-f0-9]{40}$')]
    [string]$ExpectedCommit,
    [Parameter(Mandatory, ParameterSetName = 'Services')]
    [switch]$ApproveExecutionRole,
    [Parameter(Mandatory, ParameterSetName = 'Services')]
    [switch]$ApproveReviewedImages,

    [string]$Baseline = "$HOME/StockFlow-infrastructure-evidence/STF-32/web-recovery-20261213-01/qa-catalog-inventory-web.tfvars.json"
)

$ErrorActionPreference = 'Stop'
$phase = $PSCmdlet.ParameterSetName
$root = (Resolve-Path "$PSScriptRoot/../../terraform/environments/qa").Path
$baseFile = (Resolve-Path -LiteralPath $Baseline).Path
$base = Get-Content -LiteralPath $baseFile -Raw | ConvertFrom-Json
if ($base.web_enabled -ne $true -or !$base.inventory.online -or !$base.catalog.online -or
    !$base.catalog.academy_allows_labrole -or
    $base.catalog.approved_image_digest -cne 'sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a' -or
    $base.web_bucket_name -cne 'stockflow-qa-web-b28d3122d5824b5837f3c1b043' -or
    ($base.PSObject.Properties.Name | Where-Object { $_ -notin 'catalog','inventory','web_enabled','web_bucket_name' })) {
    throw 'Expected the complete, running STF-32 QA inputs.'
}
if ($PSVersionTable.PSEdition -ne 'Desktop' -or (Get-ChildItem Env: | Where-Object Name -Match '^(AWS_|TF_)')) {
    throw 'Use Windows PowerShell 5.1 without AWS or Terraform overrides.'
}
$account = aws sts get-caller-identity --profile stockflow-qa --region us-east-1 --no-cli-pager --query Account --output text
if ($LASTEXITCODE -or $account -cne '020096734544') { throw 'Unexpected AWS account.' }
$work = git --no-optional-locks -C $root status --porcelain --untracked-files=all
if ($LASTEXITCODE -or $work) { throw 'Plan only from a clean reviewed checkout.' }
$commit = git -C $root rev-parse HEAD
if ($LASTEXITCODE -or $commit -cnotmatch '^[0-9a-f]{40}$') { throw 'Cannot identify checkout.' }
$version = terraform version -json | ConvertFrom-Json
if ($LASTEXITCODE -or $version.terraform_version -cne (Get-Content "$root/../../.terraform-version" -Raw).Trim()) {
    throw 'Use the pinned Terraform version.'
}

$inputs = @{ extended_registry_enabled = $true }
if ($phase -eq 'Services') {
    if (!$ApproveExecutionRole -or !$ApproveReviewedImages -or $commit -cne $ExpectedCommit) {
        throw 'Confirm the reviewed release, scan assessment and execution-only use of LabRole.'
    }
    $digests = @{}
    foreach ($name in 'identity','expiration') {
        $manifest = Get-Content -LiteralPath "$HOME/StockFlow-releases/release-$name-$RunId-a$Attempt.json" -Raw |
            ConvertFrom-Json
        $service = "$name-management"
        $image = $manifest.services.$service
        if ($manifest.status -cne 'PUBLISHED_AND_VERIFIED' -or $manifest.sourceRepository -cne 'StockFlow-team/stockflow' -or
            $manifest.awsAccount -cne '020096734544' -or $manifest.awsRegion -cne 'us-east-1' -or
            $manifest.targetEnvironment -cne 'QA' -or $manifest.sourceCommit -cne $ExpectedCommit -or
            $manifest.workflowRunId -cne $RunId -or $manifest.workflowAttempt -ne $Attempt -or
            $manifest.artifactName -cne "stockflow-$name-image-$Attempt" -or $manifest.artifactDigest -cnotmatch '^sha256:[0-9a-f]{64}$' -or
            $image.repository -cne "stockflow/$service" -or $image.tag -cne "sha-$ExpectedCommit-run-$RunId-a$Attempt" -or
            $image.platform -cne 'linux/amd64' -or $image.digest -cnotmatch '^sha256:[0-9a-f]{64}$') {
            throw "Unexpected release manifest for $service."
        }
        $scan = aws ecr describe-image-scan-findings --repository-name $image.repository --image-id "imageDigest=$($image.digest)" `
            --profile stockflow-qa --region us-east-1 --registry-id 020096734544 --no-cli-pager --output json `
            --query '{status:imageScanStatus.status,digest:imageId.imageDigest,counts:imageScanFindings.findingSeverityCounts}' |
            ConvertFrom-Json
        if ($LASTEXITCODE -or $scan.status -cne 'COMPLETE' -or $scan.digest -cne $image.digest -or $scan.counts.CRITICAL -gt 0) {
            throw "Resolve missing or incomplete basic scan results or critical findings for $service."
        }
        if ($scan.counts.HIGH -gt 0) { Write-Warning "Retain the required documented HIGH assessment for $service." }
        $digests[$name] = $image.digest
    }
    $inputs.extended = @{
        source_commit = $ExpectedCommit
        run_id = $RunId
        attempt = $Attempt
        approved_digests = $digests
        academy_allows_labrole = $true
    }
}
elseif (!$Registry) { throw 'Select the registry phase.' }

# Save-QaStateBackup checks the pinned QA backend in .terraform before TF_DATA_DIR is set.
$backup = & "$PSScriptRoot/Save-QaStateBackup.ps1"
if (!$backup.versionId -or !$backup.managedInstances) { throw 'Missing verified QA backup.' }
$dir = Join-Path $HOME "StockFlow-infrastructure-evidence/STF-41/$phase-$([guid]::NewGuid().ToString('N'))"
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetAccessRuleProtection($true, $false)
$acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
    [Security.Principal.WindowsIdentity]::GetCurrent().User,
    'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'
))
[IO.Directory]::CreateDirectory($dir, $acl) | Out-Null
$overlay = Join-Path $dir 'extended.tfvars.json'
[IO.File]::WriteAllText($overlay, ($inputs | ConvertTo-Json -Depth 5), [Text.UTF8Encoding]::new($false))
$plan = Join-Path $dir "$phase.tfplan"
$env:TF_DATA_DIR = Join-Path $dir 'terraform-data'
try {
    terraform "-chdir=$root" init -input=false -lockfile=readonly "-backend-config=backend.hcl" | Out-Host
    if ($LASTEXITCODE) { throw 'QA init failed.' }
    $workspace = terraform "-chdir=$root" workspace show
    if ($LASTEXITCODE -or $workspace -cne 'default') { throw 'Wrong workspace.' }
    terraform "-chdir=$root" plan -input=false "-lock-timeout=60s" "-var-file=$baseFile" "-var-file=$overlay" "-out=$plan" | Out-Host
    if ($LASTEXITCODE) { throw 'QA plan failed.' }
    [pscustomobject]@{
        Phase = $phase
        Commit = $commit
        Plan = $plan
        SHA256 = (Get-FileHash -LiteralPath $plan -Algorithm SHA256).Hash
        DataDirectory = $env:TF_DATA_DIR
        BaselineCount = $backup.managedInstances
        Backup = $backup.backup
        StateVersion = $backup.versionId
    }
}
finally { Remove-Item Env:TF_DATA_DIR }
