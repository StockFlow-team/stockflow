# Start an isolated three-service stack alongside the standard development project.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$dockerDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..\infrastructure\docker')).Path
$localFile = Join-Path $dockerDir '.env.identity-local'

function New-DevelopmentSecret {
    $buffer = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($buffer)
        return [BitConverter]::ToString($buffer).Replace('-', '')
    } finally {
        $rng.Dispose()
    }
}

# A stable, ignored local file keeps the same credentials on subsequent starts.
if (-not (Test-Path -LiteralPath $localFile)) {
    $overrides = @{
        COMPOSE_PROJECT_NAME = 'stockflow-stf38'
        CATALOG_DB_PORT = '15433'
        INVENTORY_DB_PORT = '15434'
        PRODUCT_CATALOG_HTTP_PORT = '18081'
        PRODUCT_CATALOG_GRPC_PORT = '19091'
        INVENTORY_HTTP_PORT = '18082'
    }
    $lines = foreach ($line in Get-Content -LiteralPath (Join-Path $dockerDir '.env.example')) {
        if ($line -notmatch '^([A-Z0-9_]+)=(.*)$') { continue }
        $name = $Matches[1]
        $value = $Matches[2]
        if ($overrides.ContainsKey($name)) { $value = $overrides[$name] }
        if ($value.StartsWith('replace_')) { $value = New-DevelopmentSecret }
        "$name=$value"
    }
    $file = [IO.File]::Open($localFile, [IO.FileMode]::CreateNew)
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join "`n") + "`n")
        $file.Write($bytes, 0, $bytes.Length)
    } finally {
        $file.Dispose()
    }
}

$compose = @(
    'compose', '-p', 'stockflow-stf38', '--env-file', $localFile,
    '-f', 'compose.yaml', '-f', 'compose.catalog.yaml',
    '-f', 'compose.inventory.yaml', '-f', 'compose.identity.yaml'
)

# Shell variables have higher precedence than --env-file in Docker Compose.
$previous = @{}
Push-Location $dockerDir
try {
    foreach ($line in Get-Content -LiteralPath $localFile) {
        if ($line -match '^([A-Z0-9_]+)=') {
            $name = $Matches[1]
            $previous[$name] = [Environment]::GetEnvironmentVariable($name)
            [Environment]::SetEnvironmentVariable($name, $null, 'Process')
        }
    }
    docker @compose config --quiet
    if ($LASTEXITCODE) { throw 'Invalid local Compose configuration.' }
    docker @compose up -d --wait --wait-timeout 240 product-catalog inventory-management identity-management
    if ($LASTEXITCODE) { throw 'Local stack did not become healthy.' }
    docker @compose ps
    if ($LASTEXITCODE) { throw 'Unable to list the local stack.' }
} finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
    Pop-Location
}
