#requires -Version 5.1
# StockFlow QA web demo. Use the raw access key in the browser.
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateScript({ $_ -ne [Guid]::Empty })]
    [Guid]$TenantId,

    [ValidateRange(1, 60)]
    [int]$LifetimeMinutes = 60
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$VerbosePreference = 'SilentlyContinue'
$DebugPreference = 'SilentlyContinue'

function ConvertTo-QaBase64Url([byte[]]$Bytes) {
    [Convert]::ToBase64String($Bytes).TrimEnd('=').Replace('+','-').Replace('/','_')
}

function Copy-QaWebAccessKey {
    $aws = (Get-Command aws.exe -CommandType Application | Select-Object -First 1).Source
    $history = & $aws configure get cli_history --profile stockflow-qa
    if ($LASTEXITCODE -notin 0,1 -or ($history -and $history -ne 'disabled')) {
        throw 'Cannot retrieve a signing key with AWS CLI history enabled.'
    }
    $account = & $aws sts get-caller-identity --profile stockflow-qa --region us-east-1 --no-cli-pager --query Account --output text
    if ($LASTEXITCODE -ne 0 -or $account -cne '020096734544') {
        throw 'Check the stockflow-qa Academy session and account.'
    }

    # Read AWSCURRENT over a private pipe. Never pass the key to a PowerShell
    # pipeline, to a command-line argument, to a file, or to the clipboard.
    $process = [Diagnostics.Process]::new()
    $key = $hmac = $signature = $encoded = $null
    $failure = 'Cannot read the QA signing key. Check the Academy session and Secrets Manager access.'
    try {
        $process.StartInfo.FileName = $aws
        $process.StartInfo.Arguments = @(
            'secretsmanager get-secret-value --profile stockflow-qa --region us-east-1'
            '--secret-id stockflow/qa/catalog/jwt --version-stage AWSCURRENT'
            '--query SecretString --output text --no-cli-pager --no-cli-auto-prompt'
        ) -join ' '
        $process.StartInfo.UseShellExecute = $false
        $process.StartInfo.CreateNoWindow = $true
        $process.StartInfo.RedirectStandardOutput = $true
        $process.StartInfo.RedirectStandardError = $true
        [void]$process.Start()
        $stderr = $process.StandardError.ReadToEndAsync()
        $encoded = $process.StandardOutput.ReadToEnd().Trim()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0 -or !$encoded) { throw 'Secret unavailable' }

        $failure = 'Invalid QA signing key format.'
        $key = [Convert]::FromBase64String($encoded)
        $encoded = $null
        if ($key.Length -lt 32) { throw 'Invalid key size' }
        $hmac = [Security.Cryptography.HMACSHA256]::new($key)
        [Array]::Clear($key, 0, $key.Length)

        $failure = 'Unable to sign the QA access key.'
        $now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
        $header = '{"alg":"HS256","typ":"JWT"}'
        $payload = [ordered]@{
            iss = 'stockflow-qa'
            aud = @('stockflow-qa')
            sub = 'qa-web-demo'
            tenant_id = $TenantId.ToString('D')
            scope = 'catalog.read catalog.write inventory.read inventory.write'
            iat = $now
            exp = $now + (60 * $LifetimeMinutes)
            jti = [Guid]::NewGuid().ToString('D')
        } | ConvertTo-Json -Compress
        $utf8 = [Text.Encoding]::UTF8
        $body = (ConvertTo-QaBase64Url $utf8.GetBytes($header)) + '.' + (ConvertTo-QaBase64Url $utf8.GetBytes($payload))
        $signature = $hmac.ComputeHash($utf8.GetBytes($body))
        $failure = 'Cannot copy the QA access key. Check clipboard availability.'
        Set-Clipboard -Value ($body + '.' + (ConvertTo-QaBase64Url $signature)) -ErrorAction Stop
    }
    catch { throw $failure }
    finally {
        if ($null -ne $hmac) { $hmac.Dispose() }
        if ($null -ne $key) { [Array]::Clear($key, 0, $key.Length) }
        if ($null -ne $signature) { [Array]::Clear($signature, 0, $signature.Length) }
        $encoded = $null
        $process.Dispose()
    }
}

Copy-QaWebAccessKey
