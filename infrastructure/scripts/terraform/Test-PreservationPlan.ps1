[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$PlanPath,

    # Exact destination address -> import ID, and source -> destination.
    [hashtable]$ExpectedImports = @{},
    [hashtable]$ExpectedMoves = @{},
    [string[]]$ExpectedNewOutputs = @(),

    # One additive QA change. Never combine with drift or migration exceptions.
    [switch]$QaEcsFoundation,

    # Digest of a previously reviewed, complete drift array, including all values.
    # Omit for normal operation. Any addition, omission or difference rejects the plan.
    [string]$ReviewedDriftSha256
)

$ErrorActionPreference = 'Stop'
$reason = 'plan file unavailable'

function Test-Address($Value) {
    return ($Value -is [string] -and -not [string]::IsNullOrWhiteSpace($Value))
}

function Get-QaFoundationAdditions {
    $resources = @(
        'aws_ecs_cluster.this'
        'aws_ecs_cluster_capacity_providers.this'
        foreach ($tier in 'application', 'database') {
            'aws_route_table.private["{0}"]' -f $tier
            foreach ($az in 'use1-az5', 'use1-az4') {
                'aws_subnet.private["{0}-{1}"]' -f $tier, $az
                'aws_route_table_association.private["{0}-{1}"]' -f $tier, $az
            }
        }
        foreach ($group in 'catalog', 'inventory', 'catalog-db', 'inventory-db') {
            'aws_security_group.this["{0}"]' -f $group
        }
        foreach ($link in 'catalog-db', 'inventory-db', 'grpc') {
            'aws_vpc_security_group_ingress_rule.peer["{0}"]' -f $link
            'aws_vpc_security_group_egress_rule.peer["{0}"]' -f $link
        }
    )
    $resources | ForEach-Object { "module.ecs_foundation.$_" }
}

function Confirm-Preservation($Plan) {
    $expectedCreates = @()
    if ($QaEcsFoundation) {
        $script:reason = 'QA foundation cannot use additional exceptions'
        if ($ExpectedImports.Count -or $ExpectedMoves.Count -or $ExpectedNewOutputs.Count -or
            $ReviewedDriftSha256) { throw 'Conflicting expectations' }
        $expectedCreates = @(Get-QaFoundationAdditions)
        $ExpectedNewOutputs = @('ecs_cluster_name', 'ecs_cluster_arn',
            'private_application_subnet_ids', 'private_database_subnet_ids',
            'private_route_table_ids', 'ecs_security_group_ids')
    }
    $version = (Get-Content -LiteralPath "$PSScriptRoot/../../terraform/.terraform-version" -Raw).Trim()
    if ($Plan -isnot [pscustomobject] -or
        $Plan.format_version -isnot [string] -or $Plan.format_version -cne '1.2' -or
        $Plan.terraform_version -isnot [string] -or $Plan.terraform_version -cne $version -or
        $Plan.complete -isnot [bool] -or !$Plan.complete -or
        $Plan.errored -isnot [bool] -or $Plan.errored -or
        $Plan.applyable -isnot [bool] -or
        $Plan.configuration.root_module -isnot [pscustomobject] -or
        $Plan.planned_values -isnot [pscustomobject] -or
        $Plan.resource_changes -isnot [array] -or !$Plan.resource_changes.Count) {
        throw 'Invalid or incomplete plan'
    }

    $script:reason = 'drift, deferred changes or actions'
    foreach ($key in 'deferred_changes', 'action_invocations', 'deferred_action_invocations') {
        if ($Plan.PSObject.Properties[$key] -and ($Plan.$key -isnot [array] -or $Plan.$key.Count)) {
            throw 'Unexpected changes'
        }
    }
    $drift = @()
    if ($Plan.PSObject.Properties['resource_drift']) {
        if ($Plan.resource_drift -isnot [array]) { throw 'Invalid drift' }
        $drift = $Plan.resource_drift
    }
    if ($drift.Count) {
        foreach ($entry in $drift) {
            if ($entry.mode -cne 'managed' -or !(Test-Address $entry.address) -or
                $entry.change.actions -isnot [array] -or $entry.change.actions.Count -ne 1 -or
                $entry.change.actions[0] -cne 'update' -or
                $entry.change.before -isnot [pscustomobject] -or $entry.change.after -isnot [pscustomobject]) {
                throw 'Unreviewable drift'
            }
        }
        $canonical = ConvertTo-Json -InputObject $drift -Depth 100 -Compress
        $hasher = [Security.Cryptography.SHA256]::Create()
        try {
            $digest = $hasher.ComputeHash([Text.Encoding]::UTF8.GetBytes($canonical))
            $fingerprint = [BitConverter]::ToString($digest).Replace('-', '')
        }
        finally { $hasher.Dispose() }
        $script:reason = "unreviewed drift SHA256 $fingerprint"
        if ($fingerprint -cne $ReviewedDriftSha256) { throw 'Unreviewed drift' }
        "Reviewed drift matched ($($drift.Count) resources, SHA256 $fingerprint)."
    }
    elseif ($ReviewedDriftSha256) {
        $script:reason = 'reviewed drift absent'
        throw 'Unexpected baseline'
    }
    if ($Plan.PSObject.Properties['checks']) {
        if ($Plan.checks -isnot [array]) { throw 'Invalid checks' }
        foreach ($check in $Plan.checks) {
            if ($check.status -cne 'pass') { throw 'Unresolved checks' }
        }
    }

    $addresses = @()
    $created = @()
    $imports = @()
    $moves = @()
    foreach ($item in $Plan.resource_changes) {
        $script:reason = 'invalid resource or unexpected resource action'
        $change = $item.change
        if ($item -isnot [pscustomobject] -or !(Test-Address $item.address) -or
            $addresses -ccontains $item.address -or $item.deposed -or
            $item.mode -isnot [string] -or $item.mode -cnotin 'managed', 'data' -or
            $change -isnot [pscustomobject] -or $change.actions -isnot [array] -or
            $change.actions.Count -ne 1 -or $change.actions[0] -isnot [string]) {
            throw 'Invalid resource'
        }
        $addresses += $item.address
        $moving = $null -ne $item.PSObject.Properties['previous_address']
        $importing = $null -ne $change.PSObject.Properties['importing']
        if ($item.mode -ceq 'data') {
            if ($moving -or $importing -or $change.actions[0] -cnotin 'read', 'no-op') {
                throw 'Unexpected data action'
            }
            continue
        }
        if ($change.actions[0] -ceq 'create') {
            if ($moving -or $importing -or $expectedCreates -cnotcontains $item.address -or
                $null -ne $change.before -or $change.after -isnot [pscustomobject] -or
                $item.provider_name -cne 'registry.terraform.io/hashicorp/aws') {
                throw 'Unapproved creation'
            }
            $created += $item.address
            continue
        }
        if ($change.actions[0] -cne 'no-op' -or ($moving -and $importing)) {
            throw 'Non-preserving operation'
        }

        if ($moving) {
            $script:reason = 'unexpected movement'
            $from = $item.previous_address
            if (!(Test-Address $from) -or $from -ceq $item.address -or $moves -ccontains $from -or
                $ExpectedMoves.Keys -cnotcontains $from -or
                $ExpectedMoves[$from] -isnot [string] -or $ExpectedMoves[$from] -cne $item.address) {
                throw 'Move mismatch'
            }
            $moves += $from
        }
        if ($importing) {
            $script:reason = 'unexpected import address or ID'
            $id = $change.importing.id
            if ($change.importing -isnot [pscustomobject] -or !(Test-Address $id) -or
                $ExpectedImports.Keys -cnotcontains $item.address -or
                $ExpectedImports[$item.address] -isnot [string] -or $ExpectedImports[$item.address] -cne $id) {
                throw 'Import mismatch'
            }
            $imports += $item.address
        }
    }
    $script:reason = 'missing expected creation'
    if ($created.Count -ne $expectedCreates.Count) { throw 'Incomplete creation set' }
    $script:reason = 'missing expected import or movement'
    if ($imports.Count -ne $ExpectedImports.Count -or $moves.Count -ne $ExpectedMoves.Count) {
        throw 'Incomplete mapping'
    }

    $script:reason = 'unexpected or missing output change'
    $added = @()
    if ($Plan.PSObject.Properties['output_changes']) {
        if ($Plan.output_changes -isnot [pscustomobject]) { throw 'Invalid outputs' }
        foreach ($output in $Plan.output_changes.PSObject.Properties) {
            $actions = $output.Value.actions
            if ($actions -isnot [array] -or $actions.Count -ne 1 -or $actions[0] -isnot [string]) {
                throw 'Invalid output'
            }
            if ($actions[0] -ceq 'no-op') { continue }
            if ($actions[0] -cne 'create' -or $ExpectedNewOutputs -cnotcontains $output.Name -or
                $output.Value.after_sensitive -isnot [bool] -or $output.Value.after_sensitive) {
                throw 'Unexpected output'
            }
            $added += $output.Name
        }
    }
    if ($added.Count -ne $ExpectedNewOutputs.Count) { throw 'Missing output' }
    if (($created.Count + $imports.Count + $moves.Count + $added.Count) -and !$Plan.applyable) {
        $script:reason = 'non-applicable plan with expected changes'
        throw 'Invalid plan'
    }
    "Preservation passed. Resources inspected $($addresses.Count), creates $($created.Count), imports $($imports.Count), moves $($moves.Count), new outputs $($added.Count). Separate approval required."
}

try {
    if (!(Test-Path -LiteralPath $PlanPath -PathType Leaf)) { throw 'Missing file' }
    $path = (Get-Item -LiteralPath $PlanPath).FullName
    $reason = 'terraform show failed'
    $json = & terraform show -json $path 2>$null
    if ($LASTEXITCODE -ne 0) { throw 'Command failed' }
    $reason = 'invalid, incomplete or unsupported plan'
    $raw = ($json -join [Environment]::NewLine).Trim()
    if (!$raw.StartsWith('{') -or !$raw.EndsWith('}')) { throw 'Invalid JSON object' }
    Confirm-Preservation (ConvertFrom-Json -InputObject $raw)
    exit 0
}
catch {
    # Never print native stderr, JSON, exception text, addresses or plan values.
    [Console]::Error.WriteLine("Preservation rejected ($reason).")
    exit 1
}
