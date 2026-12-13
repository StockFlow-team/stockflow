[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^\d+$')]
    [string]$RunId,

    [Parameter(Mandatory = $true)]
    [string]$ArchivePath,

    [ValidateSet("Core", "Identity", "Expiration")]
    [string]$ImageSet = "Core",

    [switch]$Publish,

    [string]$ExpectedCommit = "",

    [string]$ManifestDirectory = (
        Join-Path $HOME "StockFlow-releases"
    )
)

$ErrorActionPreference = "Stop"

$Repository = "StockFlow-team/stockflow"
$AwsProfile = "stockflow-qa"
$Region = "us-east-1"
$ExpectedAccount = "020096734544"

$Extended = $ImageSet -ne "Core"
$Component = $ImageSet.ToLowerInvariant()
$Services = @("product-catalog", "inventory-management")
$Payload = "stockflow-images.tar.gz"
if ($Extended) {
    $Services = @("$Component-management")
    $Payload = "$Component-management.tar.gz"
}

function Invoke-CheckedCommand {

    param(
        [string]$Program,
        [string[]]$Arguments
    )

    & $Program @Arguments

    if ($LASTEXITCODE -ne 0) {
        throw "$Program failed with exit code $LASTEXITCODE."
    }
}

function Invoke-JsonCommand {

    param(
        [string]$Program,
        [string[]]$Arguments
    )

    $Result = Invoke-CheckedCommand `
        -Program $Program `
        -Arguments $Arguments

    return ($Result | Out-String | ConvertFrom-Json)
}

function Get-ImageInformation {

    param([string]$Image)

    $Result = @(
        Invoke-JsonCommand `
            -Program "docker" `
            -Arguments @(
                "image", "inspect", $Image
            )
    )

    return $Result[0]
}

function Confirm-ImageIdentity {

    param(
        [string]$Image,
        [string]$ExpectedId,
        [string]$SourceCommit
    )

    $Info = Get-ImageInformation $Image

    if ($Info.Id -ne $ExpectedId) {
        throw "Unexpected image ID: $Image"
    }

    if (
        $Info.Os -ne "linux" -or
        $Info.Architecture -ne "amd64"
    ) {
        throw "Unexpected image platform: $Image"
    }

    $Revision =
        $Info.Config.Labels.'org.opencontainers.image.revision'

    if ($Revision -ne $SourceCommit) {
        throw "Unexpected source revision: $Image"
    }

    return $Info
}

Write-Host "`n=== WORKFLOW VALIDATION ==="

$Run = Invoke-JsonCommand `
    -Program "gh" `
    -Arguments @(
        "api",
        "repos/$Repository/actions/runs/$RunId"
    )

if (
    $Run.status -ne "completed" -or
    $Run.conclusion -ne "success"
) {
    throw "The workflow did not complete successfully."
}

if ($Run.path -ne ".github/workflows/quality-gates.yml") {
    throw "Unexpected workflow definition."
}

if ($Run.head_repository.full_name -ne $Repository) {
    throw "Unexpected source repository."
}

$Attempt = $Run.run_attempt

$IsDevelopPush = (
    $Run.event -eq "push" -and
    $Run.head_branch -eq "develop"
)

$IsValidationPr = (
    $Run.event -eq "pull_request" -and
    $Run.head_branch -eq "feature/STF-30-ecr-immutable-artifacts"
)

if (-not ($IsDevelopPush -or $IsValidationPr)) {
    throw "Unauthorized workflow source."
}

if ($Publish -or $Extended) {

    if (-not $IsDevelopPush) {
        throw "Publishing requires a successful develop push."
    }

    if ($ExpectedCommit -notmatch '^[0-9a-f]{40}$') {
        throw "A full expected commit SHA is required."
    }

    if ($Run.head_sha -ne $ExpectedCommit) {
        throw "The workflow does not match the expected commit."
    }
}

$Jobs = Invoke-JsonCommand `
    -Program "gh" `
    -Arguments @(
        "api",
        "repos/$Repository/actions/runs/$RunId/attempts/$Attempt/jobs?per_page=100"
    )

$RequiredJobs = @(
    "Backend - product-catalog",
    "Backend - inventory-management",
    "Frontend - Lint and Build",
    "Runtime - Functional, E2E and Load",
    "StockFlow Release Gate"
)

if ($Extended) {
    $RequiredJobs += @("Backend - identity-management", "Backend - expiration-management")
}

foreach ($Name in $RequiredJobs) {

    $MatchesFound = @(
        $Jobs.jobs |
            Where-Object { $_.name -eq $Name }
    )

    if (
        $MatchesFound.Count -ne 1 -or
        $MatchesFound[0].conclusion -ne "success"
    ) {
        throw "Required job did not succeed: $Name"
    }

    Write-Host "Verified: $Name"
}

$Runtime = $Jobs.jobs |
    Where-Object {
        $_.name -eq "Runtime - Functional, E2E and Load"
    }

$Steps = @("Export validated container images", "Upload validated container images")
if ($Extended) {
    $Steps += @(
        "Verify Identity tokens and tenant isolation",
        "Verify expiration, product validation and inventory independence",
        "Upload validated Identity image", "Upload validated Expiration image"
    )
}

foreach ($StepName in $Steps) {

    $Step = @(
        $Runtime.steps |
            Where-Object { $_.name -eq $StepName }
    )

    if (
        $Step.Count -ne 1 -or
        $Step[0].conclusion -ne "success"
    ) {
        throw "Required export step did not succeed."
    }
}

Write-Host "`n=== ARCHIVE INTEGRITY ==="

$ArtifactName = "stockflow-validated-images-$Attempt"
if ($Extended) { $ArtifactName = "stockflow-$Component-image-$Attempt" }

$ArtifactList = Invoke-JsonCommand `
    -Program "gh" `
    -Arguments @(
        "api",
        "repos/$Repository/actions/runs/$RunId/artifacts?per_page=100"
    )

$Artifacts = @(
    $ArtifactList.artifacts |
        Where-Object {
            $_.name -eq $ArtifactName -and
            -not $_.expired
        }
)

if ($Artifacts.Count -ne 1) {
    throw "Expected image artifact was not found."
}

$Artifact = $Artifacts[0]

$ArchivePath = (
    Resolve-Path -LiteralPath $ArchivePath
).Path

$ArchiveHash = (
    Get-FileHash `
        -LiteralPath $ArchivePath `
        -Algorithm SHA256
).Hash.ToLowerInvariant()

if ($Artifact.digest -ne "sha256:$ArchiveHash") {
    throw "GitHub artifact archive digest mismatch."
}

Write-Host "GitHub archive digest verified."

$WorkDirectory = Join-Path `
    $env:TEMP `
    "stockflow-release-$([guid]::NewGuid())"

New-Item `
    -ItemType Directory `
    -Path $WorkDirectory |
    Out-Null

$LoggedIn = $false

try {

    Expand-Archive `
        -LiteralPath $ArchivePath `
        -DestinationPath $WorkDirectory

    $ChecksumFile = Join-Path $WorkDirectory "SHA256SUMS"

    $ExpectedFiles = @(
        $Payload,
        "images.tsv",
        "build-source.txt"
    )

    $VerifiedFiles = @()

    foreach ($Line in Get-Content -LiteralPath $ChecksumFile) {

        if ($Line -notmatch '^([0-9a-fA-F]{64})\s+\*?(.+)$') {
            throw "Invalid checksum record."
        }

        $ExpectedHash = $Matches[1]
        $FileName = $Matches[2]

        if (
            $ExpectedFiles -cnotcontains $FileName -or
            $VerifiedFiles -contains $FileName
        ) {
            throw "Unexpected checksum file entry."
        }

        $ActualHash = (
            Get-FileHash `
                -LiteralPath (
                    Join-Path $WorkDirectory $FileName
                ) `
                -Algorithm SHA256
        ).Hash

        if ($ActualHash -ne $ExpectedHash) {
            throw "File checksum mismatch: $FileName"
        }

        $VerifiedFiles += $FileName

        Write-Host "Verified: $FileName"
    }

    if ($VerifiedFiles.Count -ne $ExpectedFiles.Count) {
        throw "Incomplete checksum verification."
    }

    Write-Host "`n=== SOURCE METADATA ==="

    $Source = @(
        Get-Content -LiteralPath (
            Join-Path $WorkDirectory "build-source.txt"
        )
    )

    if ($Source.Count -ne 6) {
        throw "Invalid source metadata."
    }

    $SourceCommit = $Source[0]

    if (
        $SourceCommit -notmatch '^[0-9a-f]{40}$' -or
        $Source[1] -ne $RunId -or
        $Source[2] -ne "$Attempt" -or
        $Source[3] -ne $Run.event -or
        $Source[5] -ne $Repository
    ) {
        throw "Source metadata mismatch."
    }

    if ($IsDevelopPush) {

        if (
            $Source[4] -ne "refs/heads/develop" -or
            $SourceCommit -ne $Run.head_sha
        ) {
            throw "Develop source verification failed."
        }

    } else {

        if ($Source[4] -notmatch '^refs/pull/\d+/merge$') {
            throw "Unexpected pull request reference."
        }
    }

    $Tag = "sha-$SourceCommit-run-$RunId-a$Attempt"

    $Rows = @(
        Import-Csv `
            -LiteralPath (
                Join-Path $WorkDirectory "images.tsv"
            ) `
            -Delimiter "`t"
    )

    if ($Rows.Count -ne $Services.Count) {
        throw "Unexpected image metadata count."
    }

    foreach ($Service in $Services) {

        $Entry = @(
            $Rows |
                Where-Object { $_.service -eq $Service }
        )

        if (
            $Entry.Count -ne 1 -or
            $Entry[0].image -ne "stockflow-ci/${Service}:$Tag" -or
            $Entry[0].imageId -notmatch '^sha256:[0-9a-f]{64}$' -or
            $Entry[0].platform -ne "linux/amd64"
        ) {
            throw "Invalid metadata for $Service."
        }
    }

    Write-Host "Source commit: $SourceCommit"
    Write-Host "Image tag: $Tag"

    Write-Host "`n=== LOAD VALIDATED IMAGES ==="

    Invoke-CheckedCommand `
        -Program "docker" `
        -Arguments @(
            "image",
            "load",
            "--input",
            (Join-Path $WorkDirectory $Payload)
        )

    foreach ($Row in $Rows) {

        Confirm-ImageIdentity `
            -Image $Row.image `
            -ExpectedId $Row.imageId `
            -SourceCommit $SourceCommit |
            Out-Null

        Write-Host "Image verified: $($Row.service)"
    }

    if (-not $Publish) {

        Write-Host "`nVALIDATION SUCCESSFUL"

        Write-Host "No images were published to AWS."

        return
    }

    Write-Host "`n=== AWS QA VALIDATION ==="

    $Identity = Invoke-JsonCommand `
        -Program "aws" `
        -Arguments @(
            "sts", "get-caller-identity",
            "--profile", $AwsProfile,
            "--region", $Region,
            "--output", "json",
            "--no-cli-pager"
        )

    if ($Identity.Account -ne $ExpectedAccount) {
        throw "Unexpected AWS account."
    }

    $Registry =
        "$ExpectedAccount.dkr.ecr.$Region.amazonaws.com"

    foreach ($Service in $Services) {

        $Repo = Invoke-JsonCommand `
            -Program "aws" `
            -Arguments @(
                "ecr", "describe-repositories",
                "--repository-names", "stockflow/$Service",
                "--profile", $AwsProfile,
                "--region", $Region,
                "--output", "json",
                "--no-cli-pager"
            )

        if (
            $Repo.repositories[0].imageTagMutability -ne
                "IMMUTABLE"
        ) {
            throw "Repository tags are not immutable."
        }

        if ($Extended -and ($Repo.repositories.Count -ne 1 -or
            $Repo.repositories[0].repositoryName -cne "stockflow/$Service" -or
            $Repo.repositories[0].imageScanningConfiguration.scanOnPush -ne $true)) {
            throw "Expected a private QA repository with scan on push."
        }

        if (
            $Repo.repositories[0].registryId -ne
                $ExpectedAccount
        ) {
            throw "Unexpected ECR repository account."
        }
    }

    Write-Host "`n=== ECR AUTHENTICATION ==="

    $Password = Invoke-CheckedCommand `
        -Program "aws" `
        -Arguments @(
            "ecr", "get-login-password",
            "--profile", $AwsProfile,
            "--region", $Region
        )

    try {

        $Password |
            docker login `
                --username AWS `
                --password-stdin $Registry

        if ($LASTEXITCODE -ne 0) {
            throw "Docker ECR authentication failed."
        }

        $LoggedIn = $true

    } finally {

        Remove-Variable Password -ErrorAction SilentlyContinue
    }

    $PublishedServices = [ordered]@{}

    foreach ($Row in $Rows) {

        $Service = $Row.service
        $EcrRepository = "stockflow/$Service"
        $Uri = "$Registry/$EcrRepository"
        $Target = "${Uri}:$Tag"

        Write-Host "`n=== PUBLISH $Service ==="

        $Existing = Invoke-JsonCommand `
            -Program "aws" `
            -Arguments @(
                "ecr", "describe-images",
                "--repository-name", $EcrRepository,
                "--filter", "tagStatus=TAGGED",
                "--profile", $AwsProfile,
                "--region", $Region,
                "--output", "json",
                "--no-cli-pager"
            )

        $ExistingTag = @(
            $Existing.imageDetails |
                Where-Object {
                    $_.imageTags -contains $Tag
                }
        )

        if ($ExistingTag.Count -eq 0) {

            Invoke-CheckedCommand `
                -Program "docker" `
                -Arguments @(
                    "image", "tag",
                    $Row.image, $Target
                )

            # The new services pin the tagged executable, never a multi-platform index.
            $PushArgs = @("push", $Target)
            if ($Extended) { $PushArgs = @("image", "push", "--platform", "linux/amd64", $Target) }
            Invoke-CheckedCommand -Program "docker" -Arguments $PushArgs

        } elseif ($ExistingTag.Count -eq 1) {

            Write-Host "Tag already exists. Verifying content."

        } else {

            throw "Unexpected registry image state."
        }

        $Remote = Invoke-JsonCommand `
            -Program "aws" `
            -Arguments @(
                "ecr", "describe-images",
                "--repository-name", $EcrRepository,
                "--image-ids", "imageTag=$Tag",
                "--profile", $AwsProfile,
                "--region", $Region,
                "--output", "json",
                "--no-cli-pager"
            )

        $Detail = $Remote.imageDetails[0]
        $Digest = $Detail.imageDigest

        if ($Digest -notmatch '^sha256:[0-9a-f]{64}$') {
            throw "Invalid registry digest."
        }

        if ($Extended) {
            $Batch = Invoke-JsonCommand -Program "aws" -Arguments @(
                "ecr", "batch-get-image", "--repository-name", $EcrRepository,
                "--image-ids", "imageDigest=$Digest", "--profile", $AwsProfile,
                "--region", $Region, "--output", "json", "--no-cli-pager"
            )
            if ($Batch.failures.Count -or $Batch.images.Count -ne 1 -or
                $Batch.images[0].imageId.imageDigest -cne $Digest -or
                ($Batch.images[0].imageManifest | ConvertFrom-Json).config.digest -cne $Row.imageId) {
                throw "Expected the validated single-platform executable manifest."
            }
        }

        $DigestReference = "$Uri@$Digest"

        Invoke-CheckedCommand `
            -Program "docker" `
            -Arguments @(
                "pull",
                "--platform", "linux/amd64",
                $DigestReference
            )

        Confirm-ImageIdentity `
            -Image $DigestReference `
            -ExpectedId $Row.imageId `
            -SourceCommit $SourceCommit |
            Out-Null

        $PublishedServices[$Service] = [ordered]@{
            repository = $EcrRepository
            uri = $Uri
            tag = $Tag
            digest = $Digest
            imageReference = $DigestReference
            imageId = $Row.imageId
            platform = $Row.platform
            imageSizeBytes = $Detail.imageSizeInBytes
            scanReview = "PENDING"
        }

        Write-Host "Registry image verified: $DigestReference"
    }

        Write-Host "`n=== RELEASE MANIFEST ==="

    try {

        Write-Host "[1/5] Preparing release metadata..."

        $Manifest = [ordered]@{
            schemaVersion = 1
            project = "StockFlow"
            targetEnvironment = "QA"
            awsAccount = [string]$ExpectedAccount
            awsRegion = [string]$Region
            sourceRepository = [string]$Repository
            sourceCommit = [string]$SourceCommit
            workflowRunId = [string]$RunId
            workflowRunNumber = [int]$Run.run_number
            workflowAttempt = [int]$Attempt
            workflowUrl = [string]$Run.html_url
            artifactName = [string]$ArtifactName
            artifactDigest = [string]$Artifact.digest
            verifiedAtUtc = [DateTime]::UtcNow.ToString("o")
            status = "PUBLISHED_AND_VERIFIED"
            deploymentStatus = "NOT_DEPLOYED"
            services = $PublishedServices
        }

        Write-Host "[2/5] Serializing release metadata..."

        $ManifestJson = ConvertTo-Json `
            -InputObject $Manifest `
            -Depth 10 `
            -ErrorAction Stop

        Write-Host "[3/5] Preparing manifest directory..."

        [System.IO.Directory]::CreateDirectory(
            $ManifestDirectory
        ) | Out-Null

        $ManifestName = "release-{0}-a{1}.json" -f `
            $RunId, $Attempt

        if ($Extended) { $ManifestName = "release-$Component-$RunId-a$Attempt.json" }

        $ManifestPath = Join-Path `
            $ManifestDirectory `
            $ManifestName

        $TemporaryManifestPath = "$ManifestPath.tmp"

        Write-Host "[4/5] Writing release manifest..."

        [System.IO.File]::WriteAllText(
            $TemporaryManifestPath,
            $ManifestJson,
            [System.Text.UTF8Encoding]::new($false)
        )

        Write-Host "[5/5] Verifying saved manifest..."

        $SavedManifest = Get-Content `
            -LiteralPath $TemporaryManifestPath `
            -Raw |
            ConvertFrom-Json

        if (
            $SavedManifest.sourceCommit -ne $SourceCommit -or
            $SavedManifest.workflowRunId -ne $RunId
        ) {
            throw "Saved manifest metadata verification failed."
        }

        foreach ($Service in $Services) {

            if (
                $SavedManifest.services.$Service.digest -ne
                $PublishedServices[$Service].digest
            ) {
                throw "Manifest digest mismatch: $Service"
            }
        }

        Move-Item `
            -LiteralPath $TemporaryManifestPath `
            -Destination $ManifestPath `
            -Force `
            -ErrorAction Stop

        Write-Host "`nPUBLISHING SUCCESSFUL"

        Write-Host "Release manifest: $ManifestPath"

    } catch {

        Write-Host "`nMANIFEST GENERATION FAILED" `
            -ForegroundColor Red

        Write-Host $_.Exception.Message

        Write-Host $_.ScriptStackTrace

        throw
    }

} finally {

    if ($LoggedIn) {

        docker logout $Registry |
            Out-Host
    }

    if (Test-Path -LiteralPath $WorkDirectory) {

        Remove-Item `
            -LiteralPath $WorkDirectory `
            -Recurse `
            -Force
    }
}
