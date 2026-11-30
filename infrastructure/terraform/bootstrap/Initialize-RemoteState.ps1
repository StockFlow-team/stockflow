[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet("qa", "production")]
    [string]$Environment
)

$ErrorActionPreference = "Stop"

$environments = @{
    qa = @{
        Profile   = "stockflow-qa"
        AccountId = "020096734544"
    }

    production = @{
        Profile   = "stockflow-prod"
        AccountId = "845134731814"
    }
}

$profile = $environments[$Environment].Profile
$accountId = $environments[$Environment].AccountId
$region = "us-east-1"

$bucketName = "stockflow-tfstate-$accountId-$region"

$commonArgs = @(
    "--profile", $profile,
    "--region", $region,
    "--no-cli-pager",
    "--output", "json"
)

$bucketArgs = @(
    "--bucket", $bucketName,
    "--expected-bucket-owner", $accountId
)

function Invoke-StockFlowAws {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments
    )

    $result = & aws @Arguments @commonArgs

    if ($LASTEXITCODE -ne 0) {
        throw "AWS CLI operation failed: $($Arguments -join ' ')"
    }

    return ($result -join "`n")
}

Write-Host "`n=== STOCKFLOW REMOTE STATE BOOTSTRAP ==="
Write-Host "Environment: $Environment"
Write-Host "AWS Profile: $profile"
Write-Host "Expected Account: $accountId"
Write-Host "Region: $region"
Write-Host "Bucket: $bucketName"

# 1. Validate AWS account identity.

$identity = Invoke-StockFlowAws -Arguments @(
    "sts", "get-caller-identity"
) | ConvertFrom-Json

if ([string]$identity.Account -ne $accountId) {
    throw "AWS account mismatch. Operation blocked."
}

Write-Host "[OK] AWS account validated." -ForegroundColor Green

# 2. Check whether the bucket already exists.

$inventory = Invoke-StockFlowAws -Arguments @(
    "s3api", "list-buckets"
) | ConvertFrom-Json

$existingBuckets = @(
    $inventory.Buckets | ForEach-Object { $_.Name }
)

if ($existingBuckets -contains $bucketName) {
    Write-Host "[OK] Existing bucket found."
}
else {
    Write-Host "[INFO] Creating state bucket."

    Invoke-StockFlowAws -Arguments @(
        "s3api", "create-bucket",
        "--bucket", $bucketName
    ) | Out-Null
}

# 3. Verify bucket ownership.

Invoke-StockFlowAws -Arguments (
    @("s3api", "head-bucket") + $bucketArgs
) | Out-Null

Write-Host "[OK] Bucket ownership verified."

# 4. Enable bucket versioning if necessary.

$versioningRaw = Invoke-StockFlowAws -Arguments (
    @("s3api", "get-bucket-versioning") + $bucketArgs
)

$versioningStatus = $null

if ($versioningRaw) {
    $versioningStatus = (
        $versioningRaw | ConvertFrom-Json
    ).Status
}

if ($versioningStatus -ne "Enabled") {
    Invoke-StockFlowAws -Arguments (
        @("s3api", "put-bucket-versioning") +
        $bucketArgs +
        @("--versioning-configuration", "Status=Enabled")
    ) | Out-Null

    Write-Host "[INFO] Versioning enabled."
    Write-Host "[NOTICE] Allow 15 minutes before writing state objects."
}
else {
    Write-Host "[OK] Versioning already enabled."
}

# 5. Enforce public access protection.

Invoke-StockFlowAws -Arguments (
    @("s3api", "put-public-access-block") +
    $bucketArgs +
    @(
        "--public-access-block-configuration",
        "BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true"
    )
) | Out-Null

Write-Host "[OK] Public access blocked."

# 6. Verify server-side encryption.

$encryption = Invoke-StockFlowAws -Arguments (
    @("s3api", "get-bucket-encryption") + $bucketArgs
) | ConvertFrom-Json

$algorithm = $encryption.ServerSideEncryptionConfiguration.
    Rules[0].ApplyServerSideEncryptionByDefault.SSEAlgorithm

if ($algorithm -ne "AES256") {
    throw "Unexpected encryption configuration. Review required."
}

Write-Host "[OK] AES256 encryption verified."

# 7. Inspect the existing bucket policy.

$previousPreference = $ErrorActionPreference

try {
    $ErrorActionPreference = "Continue"
    $PSNativeCommandUseErrorActionPreference = $false

    $policyOutput = & aws s3api get-bucket-policy `
        @bucketArgs @commonArgs 2>&1

    $policyExitCode = $LASTEXITCODE
}
finally {
    $ErrorActionPreference = $previousPreference
}

$policyText = (
    $policyOutput | ForEach-Object { $_.ToString() }
) -join "`n"

# 8. Configure HTTPS-only access.

if ($policyExitCode -eq 0) {
    Write-Host "[INFO] Existing policy found. Preserving it."

    $existingPolicy = (
        $policyText | ConvertFrom-Json
    ).Policy | ConvertFrom-Json

    $httpsStatement = @(
        $existingPolicy.Statement | Where-Object {
            $_.Sid -eq "DenyInsecureTransport" -and
            $_.Effect -eq "Deny" -and
            $_.Principal -eq "*" -and
            $_.Action -eq "s3:*" -and
            $_.Condition.Bool.'aws:SecureTransport' -eq "false" -and
            $_.Resource -contains "arn:aws:s3:::$bucketName" -and
            $_.Resource -contains "arn:aws:s3:::$bucketName/*"
        }
    )

    if ($httpsStatement.Count -ne 1) {
        throw "Existing bucket policy requires manual review."
    }
}
elseif ($policyText -match "NoSuchBucketPolicy") {
    $policy = @{
        Version = "2012-10-17"

        Statement = @(
            @{
                Sid       = "DenyInsecureTransport"
                Effect    = "Deny"
                Principal = "*"
                Action    = "s3:*"

                Resource = @(
                    "arn:aws:s3:::$bucketName"
                    "arn:aws:s3:::$bucketName/*"
                )

                Condition = @{
                    Bool = @{
                        "aws:SecureTransport" = "false"
                    }
                }
            }
        )
    }

    $policyFile = New-TemporaryFile

    try {
        $policy | ConvertTo-Json -Depth 10 |
            Set-Content -Path $policyFile.FullName -Encoding ASCII

        Invoke-StockFlowAws -Arguments (
            @("s3api", "put-bucket-policy") +
            $bucketArgs +
            @("--policy", "file://$($policyFile.FullName)")
        ) | Out-Null
    }
    finally {
        Remove-Item $policyFile.FullName -Force
    }

    Write-Host "[OK] HTTPS-only policy configured."
}
else {
    throw "Unable to inspect bucket policy: $policyText"
}

# 9. Verify the final security configuration.

$versioning = Invoke-StockFlowAws -Arguments (
    @("s3api", "get-bucket-versioning") + $bucketArgs
) | ConvertFrom-Json

$publicAccess = Invoke-StockFlowAws -Arguments (
    @("s3api", "get-public-access-block") + $bucketArgs
) | ConvertFrom-Json

$policyStatus = Invoke-StockFlowAws -Arguments (
    @("s3api", "get-bucket-policy-status") + $bucketArgs
) | ConvertFrom-Json

$block = $publicAccess.PublicAccessBlockConfiguration

if (
    $versioning.Status -ne "Enabled" -or
    $block.BlockPublicAcls -ne $true -or
    $block.IgnorePublicAcls -ne $true -or
    $block.BlockPublicPolicy -ne $true -or
    $block.RestrictPublicBuckets -ne $true -or
    $policyStatus.PolicyStatus.IsPublic -ne $false
) {
    throw "Bucket security validation failed."
}

Write-Host "`n=== BOOTSTRAP COMPLETED ===" -ForegroundColor Green
Write-Host "Environment: $Environment"
Write-Host "Account: $accountId"
Write-Host "Bucket: $bucketName"
Write-Host "Versioning: Enabled"
Write-Host "Encryption: AES256"
Write-Host "Public Access: Blocked"
Write-Host "Transport Policy: HTTPS Only"
Write-Host "State Backend: Ready after versioning propagation"
