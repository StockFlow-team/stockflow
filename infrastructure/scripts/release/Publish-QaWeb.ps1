#requires -Version 5.1
# Validate the extracted Quality Gates artifacts offline. Only -Publish contacts GitHub and AWS.
[CmdletBinding(DefaultParameterSetName = 'Verify')]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[0-9]+$')]
    [string]$RunId,

    [Parameter(Mandatory)]
    [ValidatePattern('^[0-9a-f]{40}$')]
    [string]$ExpectedCommit,

    [Parameter(Mandatory)]
    [string]$SitePath,

    [Parameter(Mandatory)]
    [string]$IntegrityPath,

    [Parameter(Mandatory, ParameterSetName = 'Publish')]
    [switch]$Publish,

    [Parameter(Mandatory, ParameterSetName = 'Publish')]
    [ValidatePattern('^stockflow-qa-web-[a-z0-9]{1,46}$')]
    [string]$BucketName,

    [Parameter(Mandatory, ParameterSetName = 'Publish')]
    [ValidatePattern('^[a-z0-9]{10}$')]
    [string]$ApiId,

    [Parameter(ParameterSetName = 'Publish')]
    [switch]$UpdateEntryPoints,

    [Parameter(ParameterSetName = 'Publish')]
    [switch]$RequireExtendedServices
)

$ErrorActionPreference = 'Stop'
$repository = 'StockFlow-team/stockflow'
$account = '020096734544'
$flags = @('--profile', 'stockflow-qa', '--region', 'us-east-1', '--no-cli-pager', '--output', 'json')

function Read-QaWebJson([string[]]$Arguments) {
    $response = & aws @Arguments @flags
    if ($LASTEXITCODE -ne 0) { throw "AWS read failed for $($Arguments[1])." }
    ConvertFrom-Json -InputObject ($response -join [Environment]::NewLine)
}

function Confirm-WebRelease {
    $response = gh api "repos/$repository/actions/runs/$RunId"
    if ($LASTEXITCODE -ne 0) { throw 'Cannot verify the release run.' }
    $run = ConvertFrom-Json -InputObject ($response -join [Environment]::NewLine)
    if ($run.head_repository.full_name -cne $repository -or $run.head_sha -ne $ExpectedCommit -or
        $run.path -cne '.github/workflows/quality-gates.yml' -or $run.event -cne 'push' -or
        $run.head_branch -cne 'develop' -or $run.status -cne 'completed' -or $run.conclusion -cne 'success') {
        throw 'Publishing requires the approved commit from a successful develop push.'
    }

    $script:releaseTag = "sha-$ExpectedCommit-run-$RunId-a$($run.run_attempt)"

    # A locally supplied manifest alone cannot establish the origin of a build.
    $evidence = Join-Path $HOME "StockFlow-releases/web-$RunId-$([Guid]::NewGuid().ToString('N'))"
    gh run download $RunId --repo $repository --name stockflow-web-integrity --dir $evidence
    if ($LASTEXITCODE -ne 0) { throw 'Cannot retrieve the trusted CI manifest.' }
    foreach ($name in 'build-source.txt', 'SHA256SUMS') {
        $trusted = (Get-FileHash -LiteralPath (Join-Path $evidence $name) -Algorithm SHA256).Hash
        if ($trusted -cne $metadataHashes[$name]) { throw 'Local metadata differs from the CI artifact.' }
    }
}

function Confirm-ExtendedServices {
    $cluster = 'stockflow-qa-cluster'
    $names = @('product-catalog', 'inventory-management', 'identity-management', 'expiration-management')
    $result = Read-QaWebJson (@('ecs', 'describe-services', '--cluster', $cluster, '--services') + $names)
    if ($result.failures.Count -or $result.services.Count -ne 4) { throw 'Missing QA services.' }
    foreach ($name in $names) {
        $service = $result.services | Where-Object serviceName -CEQ $name
        if ($service.status -cne 'ACTIVE' -or $service.desiredCount -ne 1 -or
            $service.runningCount -ne 1 -or $service.pendingCount -ne 0 -or
            $service.deployments.Count -ne 1 -or $service.deployments[0].rolloutState -cne 'COMPLETED') {
            throw "QA service is not stable: $name"
        }
        $running = Read-QaWebJson @('ecs', 'list-tasks', '--cluster', $cluster, '--service-name', $name)
        if ($running.taskArns.Count -ne 1) { throw "Unexpected task count for $name." }
        $task = (Read-QaWebJson @('ecs', 'describe-tasks', '--cluster', $cluster, '--tasks', $running.taskArns[0])).tasks[0]
        if ($task.lastStatus -cne 'RUNNING' -or $task.healthStatus -cne 'HEALTHY' -or
            $task.taskDefinitionArn -cne $service.taskDefinition) { throw "Unhealthy QA task: $name" }
        if ($name -in 'identity-management', 'expiration-management') {
            $image = Read-QaWebJson @('ecr', 'describe-images', '--repository-name', "stockflow/$name",
                '--image-ids', "imageTag=$releaseTag")
            $container = $task.containers | Where-Object name -CEQ $name
            if (!$container.imageDigest -or $image.imageDetails[0].imageDigest -cne $container.imageDigest) {
                throw "The running task does not match the web release: $name"
            }
        }
    }
}

$metadataHashes = @{}
foreach ($name in 'build-source.txt', 'SHA256SUMS') {
    $metadataHashes[$name] = (Get-FileHash -LiteralPath (Join-Path $IntegrityPath $name) -Algorithm SHA256).Hash
}
$source = @(Get-Content -LiteralPath (Join-Path $IntegrityPath 'build-source.txt'))
if ($source.Count -ne 2 -or $source[0] -ne $ExpectedCommit -or $source[1] -cne $RunId) {
    throw 'Unexpected web build source.'
}

$types = @{
    '.html' = 'text/html; charset=utf-8'
    '.js'   = 'text/javascript; charset=utf-8'
    '.css'  = 'text/css; charset=utf-8'
    '.svg'  = 'image/svg+xml'
    '.png'  = 'image/png'
    '.jpg'  = 'image/jpeg'
    '.jpeg' = 'image/jpeg'
    '.webp' = 'image/webp'
    '.woff' = 'font/woff'
    '.woff2' = 'font/woff2'
}
$files = @{}
foreach ($line in Get-Content -LiteralPath (Join-Path $IntegrityPath 'SHA256SUMS')) {
    # Mirror the QA listener allowlist. No absolute paths, traversal or unlisted uploads.
    if ($line -cnotmatch '^([0-9a-f]{64})  \./(index\.html|favicon\.svg|icons\.svg|assets/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-][A-Za-z0-9._-]*)$') {
        throw 'Invalid or unsupported CI manifest entry.'
    }
    $hex = $Matches[1]
    $key = $Matches[2]
    $type = $types[[IO.Path]::GetExtension($key)]
    if (!$type -or $files.ContainsKey($key)) { throw "Unsupported or duplicate asset $key." }
    $file = Get-Item -LiteralPath (Join-Path $SitePath $key)
    if (!$file.Length -or (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash -ne $hex) {
        throw "Invalid content for $key."
    }
    $bytes = for ($i = 0; $i -lt 64; $i += 2) { [Convert]::ToByte($hex.Substring($i, 2), 16) }
    $files[$key] = @{
        Path = $file.FullName
        Type = $type
        Checksum = [Convert]::ToBase64String([byte[]]$bytes)
    }
}
if (!$files.ContainsKey('index.html') -or !($files.Keys -clike 'assets/*.js')) {
    throw 'Missing index or JavaScript bundle.'
}
"Verified $($files.Count) web files for run $RunId."
if (!$Publish) { return }

Confirm-WebRelease
$identity = Read-QaWebJson @('sts', 'get-caller-identity')
if ($identity.Account -cne $account) { throw 'Unexpected QA account.' }
if ($RequireExtendedServices) {
    if ($ApiId -cne 'dr9gmbwtal' -or $BucketName -cne 'stockflow-qa-web-b28d3122d5824b5837f3c1b043') {
        throw 'Unexpected STF-41 web destination.'
    }
    Confirm-ExtendedServices
}
$stage = Read-QaWebJson @('apigatewayv2', 'get-stage', '--api-id', $ApiId, '--stage-name', '$default')
if ($stage.StageName -cne '$default') { throw 'Missing QA web stage.' }
$s3 = @('--bucket', $BucketName, '--expected-bucket-owner', $account)
$block = (Read-QaWebJson (@('s3api', 'get-public-access-block') + $s3)).PublicAccessBlockConfiguration
if (!$block.BlockPublicAcls -or !$block.BlockPublicPolicy -or !$block.IgnorePublicAcls -or !$block.RestrictPublicBuckets) {
    throw 'Incomplete S3 public access block.'
}
$encryption = (Read-QaWebJson (@('s3api', 'get-bucket-encryption') + $s3)).ServerSideEncryptionConfiguration
$policy = (Read-QaWebJson (@('s3api', 'get-bucket-policy-status') + $s3)).PolicyStatus
if ($encryption.Rules[0].ApplyServerSideEncryptionByDefault.SSEAlgorithm -cne 'AES256' -or $policy.IsPublic -ne $false) {
    throw 'Expected SSE-S3 and a private bucket policy.'
}

function Read-WebObject([string]$Key) {
    Read-QaWebJson (@('s3api', 'head-object', '--key', $Key, '--checksum-mode', 'ENABLED') + $s3)
}

# Publish immutable assets first and switch the HTML entry point last.
$keys = @($files.Keys | Where-Object { $_ -cne 'index.html' } | Sort-Object) + @('index.html')
foreach ($key in $keys) {
    $entry = $files[$key]
    $immutable = $key.StartsWith('assets/')
    $cache = if ($immutable) { 'public,max-age=31536000,immutable' } else { 'no-cache' }
    $objects = Read-QaWebJson (@('s3api', 'list-objects-v2', '--prefix', $key, '--max-keys', '1', '--no-paginate') + $s3)
    $condition = @('--if-none-match', '*')
    if ($objects.Contents.Key -ccontains $key) {
        $current = Read-WebObject $key
        if ($current.ChecksumSHA256 -ceq $entry.Checksum -and $current.ContentType -ceq $entry.Type -and
            $current.ServerSideEncryption -ceq 'AES256') {
            "Unchanged $key"
            continue
        }
        if ($immutable -or !$UpdateEntryPoints -or !$current.ETag) { throw "Refusing to overwrite $key." }
        $condition = @('--if-match', $current.ETag)
    }

    $upload = @('--key', $key, '--body', $entry.Path, '--content-type', $entry.Type,
        '--checksum-sha256', $entry.Checksum, '--server-side-encryption', 'AES256', '--cache-control', $cache)
    aws s3api put-object @flags @s3 @upload @condition | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Upload failed for $key." }
    $stored = Read-WebObject $key
    if ($stored.ChecksumSHA256 -cne $entry.Checksum -or $stored.ContentType -cne $entry.Type -or
        $stored.ServerSideEncryption -cne 'AES256') { throw "Verification failed for $key." }
    "Published $key"
}
