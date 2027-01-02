# Start the isolated development stack, optionally including Expiration, Monitoring, Alerts, Notifications,
# Replenishment and Observability.
# -WithAlerts also starts Monitoring, which publishes the events that open alerts.
# -WithNotifications also starts Alerts, which requests the notifications, and Mailpit, which receives them.
# -WithReplenishment also starts Monitoring, which publishes the events that open suggestions.
# -WithObservability starts the eight services with Prometheus and Grafana, which are not business services.
[CmdletBinding()]
param([switch]$WithExpiration, [switch]$WithMonitoring, [switch]$WithAlerts, [switch]$WithNotifications,
    [switch]$WithReplenishment, [switch]$WithObservability)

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
        MAILPIT_SMTP_PORT = '11025'
        MAILPIT_HTTP_PORT = '18025'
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

if ($WithObservability) { $WithExpiration = $WithNotifications = $WithReplenishment = $true }

# Files created before STF-45 hold the Mailpit ports of the default stack, which can run at the same time.
if ($WithNotifications) {
    $text = [IO.File]::ReadAllText($localFile)
    $updated = $text -replace '(?m)^MAILPIT_SMTP_PORT=1025(?=\r?$)', 'MAILPIT_SMTP_PORT=11025' `
        -replace '(?m)^MAILPIT_HTTP_PORT=8025(?=\r?$)', 'MAILPIT_HTTP_PORT=18025'
    if ($updated -cne $text) {
        [IO.File]::WriteAllText($localFile, $updated, [Text.UTF8Encoding]::new($false))
    }
}

$compose = @(
    'compose', '-p', 'stockflow-stf38', '--env-file', $localFile,
    '-f', 'compose.yaml', '-f', 'compose.catalog.yaml',
    '-f', 'compose.inventory.yaml', '-f', 'compose.identity.yaml'
)

$services = @('product-catalog', 'inventory-management', 'identity-management')
$optional = @()
if ($WithExpiration) { $optional += 'expiration' }
if ($WithNotifications) { $WithAlerts = $true }
if ($WithMonitoring -or $WithAlerts -or $WithReplenishment) { $optional += 'monitoring' }
if ($WithAlerts) { $optional += 'alert' }
if ($WithNotifications) { $optional += 'notification' }
if ($WithReplenishment) { $optional += 'replenishment' }
foreach ($name in $optional) {
    # Preserve all existing credentials when upgrading the STF-38 stack.
    $variables = @("$($name.ToUpperInvariant())_DB_PASSWORD")
    if ($name -eq 'alert') { $variables += 'RABBITMQ_PASSWORD' }
    foreach ($variable in $variables) {
        if (-not (Select-String -LiteralPath $localFile -Pattern "^$variable=" -Quiet)) {
            $entry = "`n$variable=$(New-DevelopmentSecret)`n"
            [IO.File]::AppendAllText($localFile, $entry, [Text.UTF8Encoding]::new($false))
        }
    }
    $compose += @('-f', "compose.$name.yaml")
    $services += "$name-management"
}

if ($WithObservability) {
    if (-not (Select-String -LiteralPath $localFile -Pattern '^GRAFANA_ADMIN_PASSWORD=' -Quiet)) {
        $entry = "`nGRAFANA_ADMIN_PASSWORD=$(New-DevelopmentSecret)`n"
        [IO.File]::AppendAllText($localFile, $entry, [Text.UTF8Encoding]::new($false))
    }
    $compose += @('-f', 'compose.observability.yaml')
    $services += @('prometheus', 'grafana')
}

# Shell variables have higher precedence than --env-file in Docker Compose.
$previous = @{}
Push-Location $dockerDir
try {
    foreach ($line in Get-Content -LiteralPath (Join-Path $dockerDir '.env.example')) {
        if ($line -match '^([A-Z0-9_]+)=') {
            $name = $Matches[1]
            $previous[$name] = [Environment]::GetEnvironmentVariable($name)
            [Environment]::SetEnvironmentVariable($name, $null, 'Process')
        }
    }
    docker @compose config --quiet
    if ($LASTEXITCODE) { throw 'Invalid local Compose configuration.' }
    docker @compose up -d --wait --wait-timeout 240 @services
    if ($LASTEXITCODE) { throw 'Local stack did not become healthy.' }
    docker @compose ps
    if ($LASTEXITCODE) { throw 'Unable to list the local stack.' }
} finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
    Pop-Location
}
