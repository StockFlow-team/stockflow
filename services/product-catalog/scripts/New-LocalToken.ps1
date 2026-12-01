
param(
    [Parameter(Mandatory = $true)]
    [Guid]$TenantId,

    [string]$Scope = "catalog.read catalog.write"
)

$ErrorActionPreference = "Stop"

$envFile = Join-Path $PSScriptRoot "../../../infrastructure/docker/.env"

if (-not (Test-Path $envFile)) {
    throw "Local .env file was not found."
}

$secretLine = Get-Content $envFile |
    Where-Object {
        $_ -match '^STOCKFLOW_LOCAL_JWT_SECRET='
    } |
    Select-Object -First 1

if (-not $secretLine) {
    throw "STOCKFLOW_LOCAL_JWT_SECRET is missing."
}

$secret = $secretLine.Substring(
    "STOCKFLOW_LOCAL_JWT_SECRET=".Length
)

$key = [System.Text.Encoding]::UTF8.GetBytes($secret)

if ($key.Length -lt 32 -or $secret -like "replace*") {
    throw "A unique local JWT secret is required."
}

function ConvertTo-Base64Url {
    param([byte[]]$Bytes)

    return [Convert]::ToBase64String($Bytes).TrimEnd("=").Replace("+", "-").Replace("/", "_")
}

$now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()

$headerJson = @{
    alg = "HS256"
    typ = "JWT"
} | ConvertTo-Json -Compress

$payloadJson = @{
    iss = "stockflow-local"
    sub = "local-developer"
    aud = @("stockflow-local")
    tenant_id = $TenantId.ToString()
    scope = $Scope
    iat = $now
    exp = $now + 3600
} | ConvertTo-Json -Compress

$header = ConvertTo-Base64Url (
    [System.Text.Encoding]::UTF8.GetBytes($headerJson)
)

$payload = ConvertTo-Base64Url (
    [System.Text.Encoding]::UTF8.GetBytes($payloadJson)
)

$unsignedToken = "$header.$payload"

$hmac = [System.Security.Cryptography.HMACSHA256]::new($key)

try {
    $signature = $hmac.ComputeHash(
        [System.Text.Encoding]::UTF8.GetBytes($unsignedToken)
    )

    $encodedSignature = ConvertTo-Base64Url $signature

    return "$unsignedToken.$encodedSignature"
}
finally {
    $hmac.Dispose()
}
