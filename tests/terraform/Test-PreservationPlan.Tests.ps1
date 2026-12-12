$ErrorActionPreference = 'Stop'
$validator = Join-Path $PSScriptRoot '../../infrastructure/scripts/terraform/Test-PreservationPlan.ps1'
$canary = 'PRIVATE_VALUE_MUST_NEVER_APPEAR'
$address = 'module.registry.aws_ecr_repository.this["example/repo"]'
$source = 'aws_ecr_repository.old'
$import = @{ ExpectedImports = @{ $address = 'example/repo' } }
$move = @{ ExpectedMoves = @{ $source = $address } }
$newOutput = @{ ExpectedNewOutputs = @('names') }
$passed = 0

# Mock only the native command. The CLI entry point, parsing and exit codes are real.
function terraform {
    if ($args.Count -ne 3 -or $args[0] -cne 'show' -or $args[1] -cne '-json' -or
        $args[2] -ne $PSCommandPath) { throw 'Unexpected invocation' }
    $global:LASTEXITCODE = $nativeExit
    if ($nativeExit) { Write-Error $canary -ErrorAction Continue }
    $payload
}

function Test-Case {
    param(
        [string]$Name, [int]$Expected, [scriptblock]$Modify = {},
        [hashtable]$Options = @{}, [int]$NativeExit = 0,
        [string]$Path = $PSCommandPath, [string]$Raw
    )
    $change = @{ actions = @('no-op'); before = @{ note = $canary }; after = @{ note = $canary } }
    $item = @{ mode = 'managed'; address = $address; change = $change }
    $plan = @{
        format_version = '1.2'; terraform_version = '1.17.2'
        configuration = @{ root_module = @{} }; planned_values = @{}
        complete = $true; errored = $false; applyable = $false
        resource_changes = @($item)
        output_changes = @{ existing = @{ actions = @('no-op') } }
    }
    & $Modify
    $payload = if ($Raw) { $Raw } else { ConvertTo-Json -InputObject $plan -Depth 12 }
    $original = [Console]::Error
    $errors = [IO.StringWriter]::new()
    try {
        [Console]::SetError($errors)
        $messages = & $validator -PlanPath $Path @Options *>&1
        $actual = $LASTEXITCODE
    }
    finally {
        [Console]::SetError($original)
        $errors.Dispose()
    }
    $text = ($messages -join ' ') + $errors.ToString()
    if ($actual -ne $Expected -or $text.Contains($canary) -or
        ($Expected -eq 0 -and !$text.Contains('Preservation passed')) -or
        ($Expected -eq 1 -and !$text.Contains('Preservation rejected'))) {
        throw "Failed $Name (expected $Expected, got $actual). Output withheld."
    }
    $script:passed++
    "PASS $Name"
}

$importChange = { $change.importing = @{ id = 'example/repo' }; $plan.applyable = $true }
$moveChange = { $item.previous_address = $source; $plan.applyable = $true }
$addOutput = {
    $plan.output_changes.names = @{ actions = @('create'); after_sensitive = $false }
    $plan.applyable = $true
}

Test-Case 'no-op and sensitive data withheld' 0
Test-Case 'expected move' 0 $moveChange $move
Test-Case 'unexpected move' 1 $moveChange
Test-Case 'missing move' 1 {} $move
Test-Case 'wrong move destination' 1 $moveChange @{ ExpectedMoves = @{ $source = 'other' } }
Test-Case 'approved import' 0 $importChange $import
Test-Case 'unexpected import' 1 $importChange
Test-Case 'missing import' 1 {} $import
Test-Case 'different import ID' 1 $importChange @{ ExpectedImports = @{ $address = 'other' } }
Test-Case 'case-sensitive address' 1 $importChange @{ ExpectedImports = @{ ($address.ToUpperInvariant()) = 'example/repo' } }
Test-Case 'unknown import identity' 1 { $change.importing = @{}; $plan.applyable = $true } $import
Test-Case 'duplicate address' 1 { $plan.resource_changes += $item }
Test-Case 'approved new output' 0 $addOutput $newOutput
Test-Case 'unapproved new output' 1 $addOutput
Test-Case 'missing new output' 1 {} $newOutput
Test-Case 'changed output' 1 { $plan.output_changes.existing.actions = @('update') }
Test-Case 'data source read' 0 { $item.mode = 'data'; $change.actions = @('read') }
foreach ($action in 'create', 'update', 'delete', 'forget', 'read', 'unknown') {
    Test-Case "managed $action rejected" 1 { $change.actions = @($action) }
}
Test-Case 'replace destroy first' 1 { $change.actions = @('delete', 'create') }
Test-Case 'replace create first' 1 { $change.actions = @('create', 'delete') }
$observed = [ordered]@{
    address = 'example.observed'; mode = 'managed'
    change = [ordered]@{ actions = @('update'); before = @{ id = '1' }; after = @{ id = '2' } }
}
$review = ConvertTo-Json -InputObject @($observed) -Compress -Depth 12
$hash = [Security.Cryptography.SHA256]::Create()
$reviewed = @{ ReviewedDriftSha256 = [BitConverter]::ToString($hash.ComputeHash([Text.Encoding]::UTF8.GetBytes($review))).Replace('-', '') }
$hash.Dispose()
Test-Case 'drift' 1 { $plan.resource_drift = @($observed) }
Test-Case 'reviewed drift' 0 { $plan.resource_drift = @($observed) } $reviewed
Test-Case 'missing reviewed drift' 1 {} $reviewed
Test-Case 'different drift value' 1 { $observed.change.after.id = '3'; $plan.resource_drift = @($observed) } $reviewed
Test-Case 'review cannot authorize an update' 1 { $observed.change.after.id = '2'; $plan.resource_drift = @($observed); $change.actions = @('update') } $reviewed
Test-Case 'deferred' 1 { $plan.deferred_changes = @($item) }
Test-Case 'action invocation' 1 { $plan.action_invocations = @($item) }
Test-Case 'failed check' 1 { $plan.checks = @(@{ status = 'fail' }) }
Test-Case 'malformed JSON withheld' 1 -Raw "{invalid $canary}"
Test-Case 'unknown format' 1 { $plan.format_version = '2.0' }
Test-Case 'incomplete' 1 { $plan.complete = $false }
Test-Case 'invalid boolean' 1 { $plan.complete = 'true' }
Test-Case 'errored' 1 { $plan.errored = $true }
Test-Case 'missing resource changes' 1 { $plan.Remove('resource_changes') }
Test-Case 'malformed action list' 1 { $change.actions = 'no-op' }
Test-Case 'terraform command failed with valid JSON' 1 -NativeExit 1
Test-Case 'missing file' 1 -Path "$PSCommandPath.absent"

$foundation = @{ QaEcsFoundation = $true }
$addFoundation = {
    $plan.applyable = $true
    $resources = @(
        'aws_ecs_cluster.this'
        'aws_ecs_cluster_capacity_providers.this'
        foreach ($tier in 'application','database') {
            'aws_route_table.private["{0}"]' -f $tier
            foreach ($zone in 'use1-az4','use1-az5') {
                'aws_subnet.private["{0}-{1}"]' -f $tier,$zone
                'aws_route_table_association.private["{0}-{1}"]' -f $tier,$zone
            }
        }
        foreach ($group in 'catalog','inventory','catalog-db','inventory-db') {
            'aws_security_group.this["{0}"]' -f $group
        }
        foreach ($direction in 'ingress','egress') {
            foreach ($pair in 'grpc','inventory-db','catalog-db') {
                'aws_vpc_security_group_{0}_rule.peer["{1}"]' -f $direction,$pair
            }
        }
    )
    foreach ($resource in $resources) {
        $plan.resource_changes += @{
            mode = 'managed'; address = "module.ecs_foundation.$resource"
            provider_name = 'registry.terraform.io/hashicorp/aws'
            change = @{ actions = @('create'); before = $null; after = @{} }
        }
    }
    foreach ($name in 'ecs_cluster_name','ecs_cluster_arn','private_application_subnet_ids',
            'private_database_subnet_ids','private_route_table_ids','ecs_security_group_ids') {
        $plan.output_changes[$name] = @{ actions = @('create'); after_sensitive = $false }
    }
}
Test-Case 'QA foundation exact additions' 0 $addFoundation $foundation
Test-Case 'foundation needs explicit switch' 1 $addFoundation
Test-Case 'foundation missing creation' 1 {
    & $addFoundation
    $plan.resource_changes = $plan.resource_changes[0..21]
} $foundation
Test-Case 'foundation rejects unplanned substitution' 1 {
    & $addFoundation
    $plan.resource_changes[1].address = 'module.ecs_foundation.aws_nat_gateway.unexpected'
} $foundation
Test-Case 'foundation rejects existing resource update' 1 {
    & $addFoundation
    $change.actions = @('update')
} $foundation
Test-Case 'foundation rejects imports' 1 {
    & $addFoundation
    $plan.resource_changes[1].change.importing = @{ id = 'existing' }
} $foundation
Test-Case 'foundation rejects drift' 1 {
    & $addFoundation
    $plan.resource_drift = @($observed)
} $foundation
Test-Case 'foundation rejects drift exceptions' 1 $addFoundation ($foundation + $reviewed)

$release = @{ QaCatalog = 'Deployment'; ApprovedCatalogDigest = 'sha256:' + ('a' * 64) }
$catalog = {
    $plan.applyable = $true
    $plan.variables = @{ catalog = @{ value = @{
        approved_image_digest = $release.ApprovedCatalogDigest; academy_allows_labrole = $true
    } } }
    foreach ($n in 2..36) {
        $plan.resource_changes += @{ mode = 'managed'; address = "base[$n]"; change = $change }
    }
    $additions = @(
        'aws_cloudwatch_log_group.catalog[0]', 'aws_db_instance.catalog[0]',
        'aws_db_parameter_group.catalog[0]', 'aws_db_subnet_group.catalog[0]',
        'aws_security_group.workload_endpoints[0]', 'aws_vpc_endpoint.layers[0]',
        'aws_vpc_security_group_egress_rule.catalog_https[0]', 'aws_vpc_security_group_egress_rule.catalog_layers[0]',
        'aws_vpc_security_group_ingress_rule.workload_https["catalog"]',
        'aws_vpc_security_group_ingress_rule.workload_https["web"]',
        'terraform_data.catalog_init[0]', 'module.catalog[0].aws_ecs_task_definition.this',
        'module.catalog[0].aws_ecs_service.this'
        foreach ($name in 'app','flyway','jwt','tls') { 'aws_secretsmanager_secret.catalog["{0}"]' -f $name }
        foreach ($name in 'ecr.api','ecr.dkr','logs','secretsmanager') { 'aws_vpc_endpoint.workload["{0}"]' -f $name }
    )
    foreach ($resource in $additions) {
        $after = @{ region = 'us-east-1' }
        $provider = 'registry.terraform.io/hashicorp/aws'
        switch ($resource) {
            'terraform_data.catalog_init[0]' { $provider = 'terraform.io/builtin/terraform' }
            'aws_db_instance.catalog[0]' {
                $after += @{
                    engine = 'postgres'; engine_version = '17'; instance_class = 'db.t4g.micro'
                    allocated_storage = 20; storage_type = 'gp2'; monitoring_interval = 0
                    publicly_accessible = $false; storage_encrypted = $true
                    deletion_protection = $true; manage_master_user_password = $true
                }
            }
            'module.catalog[0].aws_ecs_task_definition.this' {
                $after += @{ execution_role_arn = 'arn:aws:iam::020096734544:role/LabRole'
                    cpu = '512'; memory = '1024'; network_mode = 'awsvpc' }
            }
            'module.catalog[0].aws_ecs_service.this' {
                $after += @{ desired_count = 1; launch_type = 'FARGATE'; enable_execute_command = $false
                    network_configuration = @(@{ assign_public_ip = $false }) }
            }
        }
        $plan.resource_changes += @{ mode = 'managed'; address = $resource; provider_name = $provider
            change = @{ actions = @('create'); after = $after } }
    }
    $plan.checks = @(@{
        address = @{ kind = 'var'; to_display = 'module.catalog.var.secret_refs' }; status = 'unknown'
        instances = @(@{ address = @{ to_display = 'module.catalog[0].var.secret_refs' }; status = 'unknown' })
    })
    foreach ($key in 'catalog_database','catalog_service') {
        $plan.output_changes[$key] = @{ actions = @('create'); after_sensitive = $false }
    }
}
Test-Case 'private catalog from foundation' 0 $catalog $release
Test-Case 'reject unsupported Academy RDS storage' 1 {
    & $catalog
    $db = $plan.resource_changes | Where-Object address -EQ 'aws_db_instance.catalog[0]'
    $db.change.after.storage_type = 'gp3'
} $release
Test-Case 'reject Academy enhanced monitoring' 1 {
    & $catalog
    $db = $plan.resource_changes | Where-Object address -EQ 'aws_db_instance.catalog[0]'
    $db.change.after.monitoring_interval = 60
} $release
Test-Case 'reject unapproved digest' 1 {
    & $catalog
    $plan.variables.catalog.value.approved_image_digest = 'sha256:' + ('b' * 64)
} $release
Test-Case 'reject unresolved image checks' 1 {
    & $catalog
    $plan.checks[0].address.to_display = 'module.catalog.var.image'
} $release
Test-Case 'reject catalog task role' 1 {
    & $catalog
    $td = $plan.resource_changes | Where-Object address -Like '*aws_ecs_task_definition.this'
    $td.change.after.task_role_arn = $td.change.after.execution_role_arn
} $release
Test-Case 'reject public catalog' 1 {
    & $catalog
    $svc = $plan.resource_changes | Where-Object address -Like '*aws_ecs_service.this'
    $svc.change.after.network_configuration[0].assign_public_ip = $true
} $release
Test-Case 'reject existing update with catalog' 1 {
    & $catalog
    $change.actions = @('update')
} $release
"Passed $passed preservation tests."
exit 0
