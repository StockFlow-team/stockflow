# Windows PowerShell 5.1. All AWS calls are reads. New snapshot directories
# are private from creation, including while the AWS CLI writes the bytes.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../../terraform/environments/qa").Path
$account = '020096734544'
$region = 'us-east-1'
$awsProfile = 'stockflow-qa'
$bucket = "stockflow-tfstate-$account-$region"
$key = 'stockflow/qa/terraform.tfstate'
$ownerArgs = @('--bucket', $bucket, '--expected-bucket-owner', $account)
$objectArgs = $ownerArgs + @('--key', $key)
$awsArgs = @('--profile', $awsProfile, '--region', $region, '--no-cli-pager', '--output', 'json')

function Read-QaMetadata([string[]]$Arguments) {
    $lines = & aws @Arguments @awsArgs 2>$null
    if ($LASTEXITCODE -ne 0) { throw "AWS read failed ($($Arguments[1])). Check the lab session and permissions." }
    try { return ConvertFrom-Json -InputObject ($lines -join [Environment]::NewLine) }
    catch { throw 'Invalid AWS metadata response.' }
}

function Read-StateSummary([string]$Path) {
    try {
        $encoding = [Text.UTF8Encoding]::new($false, $true)
        $state = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($Path, $encoding))
        if ($state.version -ne 4 -or $state.lineage -notmatch '^[0-9a-fA-F-]{36}$' -or
            ($state.serial -isnot [long] -and $state.serial -isnot [int]) -or $state.serial -lt 0 -or
            !$state.terraform_version -or $state.resources -isnot [array] -or !$state.resources.Count -or
            $state.outputs.environment.value -cne 'qa' -or $state.outputs.aws_region.value -cne $region) {
            throw 'State identity mismatch'
        }
        $managed = @($state.resources | Where-Object mode -CEQ 'managed' |
            ForEach-Object { $_.instances })
        if (!$managed.Count -or ($managed | Where-Object { !$_.attributes.id -or $_.deposed })) {
            throw 'Incomplete resource metadata'
        }
        return [ordered]@{
            lineage          = $state.lineage
            serial           = $state.serial
            terraformVersion = $state.terraform_version
            managedInstances = $managed.Count
            sha256           = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash
        }
    }
    catch { throw 'Snapshot verification failed. Inspect the private copy locally.' }
}

if ($PSVersionTable.PSEdition -ne 'Desktop') { throw 'Run with Windows PowerShell 5.1 for Windows ACL support.' }
if (Get-ChildItem Env: | Where-Object Name -Match '^(AWS_|TF_)') {
    throw 'Review AWS and Terraform environment overrides. Use a clean shell.'
}
if (Test-Path -LiteralPath "$root/.terraform/environment") {
    if ((Get-Content -LiteralPath "$root/.terraform/environment" -Raw).Trim() -cne 'default') {
        throw 'Unexpected workspace.'
    }
}

try {
    $metadata = (Get-Content -LiteralPath "$root/.terraform/terraform.tfstate" -Raw | ConvertFrom-Json).backend
}
catch { throw 'Cannot verify local backend metadata.' }
$config = $metadata.config
$unexpected = $config.PSObject.Properties | Where-Object {
    $null -ne $_.Value -and $_.Name -notin 'bucket', 'key', 'profile', 'region', 'encrypt', 'use_lockfile', 'allowed_account_ids'
}
if ($unexpected -or $metadata.type -cne 's3' -or $config.profile -cne $awsProfile -or
    $config.bucket -cne $bucket -or $config.key -cne $key -or $config.region -cne $region -or
    $config.allowed_account_ids.Count -ne 1 -or $config.allowed_account_ids[0] -cne $account -or
    $config.encrypt -ne $true -or $config.use_lockfile -ne $true -or
    (Get-FileHash "$root/backend.hcl").Hash -ne (Get-FileHash "$root/backend.hcl.example").Hash) {
    throw 'Unexpected QA backend. Review before continuing.'
}

$identity = Read-QaMetadata @('sts', 'get-caller-identity')
if ($identity.Account -cne $account) { throw 'Unexpected account.' }
$versioning = Read-QaMetadata (@('s3api', 'get-bucket-versioning') + $ownerArgs)
$head = Read-QaMetadata (@('s3api', 'head-object') + $objectArgs)
if ($versioning.Status -cne 'Enabled' -or !$head.VersionId -or $head.VersionId -ceq 'null' -or
    !$head.ServerSideEncryption) { throw 'Expected an encrypted, versioned state object.' }

$evidence = Join-Path $HOME 'StockFlow-infrastructure-evidence/STF-31'
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfffZ')
$folder = "qa-$stamp-$([Guid]::NewGuid().ToString('N'))"
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetAccessRuleProtection($true, $false)
$acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
    [Security.Principal.WindowsIdentity]::GetCurrent().User,
    'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'
))
foreach ($kind in 'backups', 'recovery') {
    $dir = Join-Path $evidence "$kind/$folder"
    if (Test-Path -LiteralPath $dir) { throw 'Snapshot directory exists.' }
    [IO.Directory]::CreateDirectory($dir, $acl) | Out-Null
}
$backup = Join-Path $evidence "backups/$folder/terraform.tfstate"
$recovered = Join-Path $evidence "recovery/$folder/terraform.tfstate"
$download = Read-QaMetadata (@('s3api', 'get-object') + $objectArgs + @('--version-id', $head.VersionId, $backup))
if ($download.VersionId -cne $head.VersionId -or (Get-Item -LiteralPath $backup).Length -ne $head.ContentLength) {
    throw 'State object version or length mismatch.'
}
$summary = Read-StateSummary $backup
[IO.File]::Copy($backup, $recovered)
$check = Read-StateSummary $recovered
if (($summary | ConvertTo-Json -Compress) -cne ($check | ConvertTo-Json -Compress)) {
    throw 'Recovery mismatch.'
}
$current = Read-QaMetadata (@('s3api', 'head-object') + $objectArgs)
if ($current.VersionId -cne $head.VersionId) { throw 'State advanced while backing up. Review before planning.' }
$summary['versionId'] = $head.VersionId
$summary['bucket'] = $bucket
$summary['key'] = $key
$summary['backup'] = $backup
$summary['verifiedRecovery'] = $recovered
$summary | ConvertTo-Json | Set-Content -LiteralPath "$backup.metadata.json" -Encoding UTF8
[pscustomobject]$summary
