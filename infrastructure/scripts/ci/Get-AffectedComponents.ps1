[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Base,

    [Parameter(Mandatory = $true)]
    [string]$Head
)

$ErrorActionPreference = "Stop"

git rev-parse --verify "$Base^{commit}" | Out-Null

if ($LASTEXITCODE -ne 0) {
    throw "Invalid base commit."
}

git rev-parse --verify "$Head^{commit}" | Out-Null

if ($LASTEXITCODE -ne 0) {
    throw "Invalid head commit."
}

$ChangedFiles = @(
    git diff --name-only --no-renames $Base $Head --
)

if ($LASTEXITCODE -ne 0) {
    throw "Unable to determine changed files."
}

$Affected = [ordered]@{
    "product-catalog" = $false
    "inventory-management" = $false
    "web" = $false
    "desktop" = $false
    "mobile" = $false
}

$FullValidation = $false

foreach ($File in $ChangedFiles) {

    switch -Regex ($File) {

        '^docs/' {
            continue
        }

        '^(README|CONTRIBUTING)\.md$' {
            continue
        }

        '^services/product-catalog/' {

            $Affected["product-catalog"] = $true
            $FullValidation = $true

            continue
        }

        '^services/inventory-management/' {

            $Affected["inventory-management"] = $true
            $FullValidation = $true

            continue
        }

        '^contracts/' {

            $Affected["product-catalog"] = $true
            $Affected["inventory-management"] = $true

            $Affected["web"] = $true
            $Affected["desktop"] = $true
            $Affected["mobile"] = $true

            $FullValidation = $true

            continue
        }

        '^apps/web/' {

            $Affected["web"] = $true
            $FullValidation = $true

            continue
        }

        '^apps/desktop/' {

            $Affected["desktop"] = $true
            $FullValidation = $true

            continue
        }

        '^apps/mobile/' {

            $Affected["mobile"] = $true
            $FullValidation = $true

            continue
        }

        '^packages/|^(package\.json|package-lock\.json|turbo\.json)$' {

            $Affected["web"] = $true
            $Affected["desktop"] = $true
            $Affected["mobile"] = $true

            $FullValidation = $true

            continue
        }

        '^infrastructure/docker/Dockerfile\.ci$' {

            $Affected["product-catalog"] = $true
            $Affected["inventory-management"] = $true
            $FullValidation = $true

            continue
        }

        default {

            # Conservative fallback for unknown or shared paths.

            foreach ($Component in @($Affected.Keys)) {
                $Affected[$Component] = $true
            }

            $FullValidation = $true
        }
    }
}

[PSCustomObject]@{
    Base = $Base
    Head = $Head
    ChangedFiles = $ChangedFiles

    AffectedComponents = @(
        $Affected.Keys |
            Where-Object { $Affected[$_] }
    )

    CandidateReusableComponents = @(
        $Affected.Keys |
            Where-Object { -not $Affected[$_] }
    )

    IntegratedValidationRecommended = $FullValidation

    Mode = "REPORT_ONLY"
} | ConvertTo-Json -Depth 5
