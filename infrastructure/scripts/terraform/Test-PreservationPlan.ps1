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

    # STF-32 plans from the 36-resource baseline only.
    [ValidateSet('Prerequisites','Deployment')]
    [string]$QaCatalog,
    [string]$ApprovedCatalogDigest,

    # Inventory extends the running Catalog baseline. Bind the review to one
    # saved plan, including expressions with ARNs generated only at apply time.
    [switch]$QaInventory,
    # Only the failed local initializer and the two pending ECS creations.
    [switch]$InventoryRecovery,
    [int]$InventoryBaselineCount,
    [string]$ReviewedInventoryPlanSha256,

    # Public web access on the recovered, 79-resource QA baseline.
    [switch]$QaWeb,
    # Only the partial web deployment with the existing, externally owned bucket.
    [switch]$WebRecovery,
    [string]$ReviewedWebPlanSha256,

    [ValidateSet('Registry','Services')]
    [string]$QaExtended,
    [int]$ExtendedBaselineCount,
    [string]$ReviewedExtendedPlanSha256,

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

function Get-QaCatalogAdditions {
    'aws_cloudwatch_log_group.catalog[0]'
    'aws_db_instance.catalog[0]'
    'aws_db_parameter_group.catalog[0]'
    'aws_db_subnet_group.catalog[0]'
    foreach ($name in 'app','flyway','jwt','tls') {
        'aws_secretsmanager_secret.catalog["{0}"]' -f $name
    }
    'aws_security_group.workload_endpoints[0]'
    'aws_vpc_endpoint.layers[0]'
    foreach ($name in 'ecr.api','ecr.dkr','logs','secretsmanager') {
        'aws_vpc_endpoint.workload["{0}"]' -f $name
    }
    'aws_vpc_security_group_egress_rule.catalog_https[0]'
    'aws_vpc_security_group_egress_rule.catalog_layers[0]'
    'aws_vpc_security_group_ingress_rule.workload_https["catalog"]'
    'aws_vpc_security_group_ingress_rule.workload_https["web"]'
    if ($QaCatalog -eq 'Deployment') {
        'terraform_data.catalog_init[0]'
        'module.catalog[0].aws_ecs_task_definition.this'
        'module.catalog[0].aws_ecs_service.this'
    }
}

function Get-QaInventoryAdditions {
    'aws_cloudwatch_log_group.inventory[0]'
    'aws_db_instance.inventory[0]'
    'aws_db_parameter_group.inventory[0]'
    foreach ($name in 'app','flyway','tls') {
        'aws_secretsmanager_secret.inventory["{0}"]' -f $name
    }
    foreach ($type in 'lb','lb_listener','lb_target_group','route53_record','route53_zone','security_group') {
        "aws_$type.catalog_grpc[0]"
    }
    foreach ($name in 'inventory_https','inventory_layers','inventory_to_nlb','nlb_to_catalog') {
        "aws_vpc_security_group_egress_rule.$name[0]"
    }
    'aws_vpc_security_group_ingress_rule.catalog_from_nlb[0]'
    'aws_vpc_security_group_ingress_rule.nlb_from_inventory[0]'
    'aws_vpc_security_group_ingress_rule.workload_https["inventory"]'
    'terraform_data.inventory_init[0]'
    'module.inventory[0].aws_ecs_service.this'
    'module.inventory[0].aws_ecs_task_definition.this'
}

function Confirm-InventoryUpdate($Item) {
    $change = $Item.change
    $old = $change.before
    $new = $change.after
    if ($Item.provider_name -cne 'registry.terraform.io/hashicorp/aws' -or !$old.id -or
        $old.id -cne $new.id -or $new.region -cne 'us-east-1') { throw 'Changed identity' }

    $fields = @($old.PSObject.Properties.Name) + @($new.PSObject.Properties.Name)
    $changed = @(foreach ($key in ($fields | Sort-Object -Unique)) {
        $before = ConvertTo-Json -InputObject $old.$key -Depth 100 -Compress
        $after = ConvertTo-Json -InputObject $new.$key -Depth 100 -Compress
        $pending = ConvertTo-Json -InputObject $change.after_unknown.$key -Depth 100 -Compress
        if ($before -cne $after -or $pending -cmatch 'true') { $key }
    })
    if ($Item.address -ceq 'module.catalog[0].aws_ecs_service.this') {
        $target = $new.load_balancer[0]
        if (($changed -join ',') -cne 'health_check_grace_period_seconds,load_balancer' -or
            $old.load_balancer.Count -or $new.load_balancer.Count -ne 1 -or
            $new.name -cne 'product-catalog' -or $new.desired_count -ne 1 -or
            !$old.task_definition -or $new.task_definition -cne $old.task_definition -or
            $new.health_check_grace_period_seconds -ne 90 -or $target.container_port -ne 9091 -or
            $target.container_name -cne 'product-catalog' -or $target.elb_name -or
            $change.after_unknown.load_balancer[0].target_group_arn -ne $true) {
            throw 'Unexpected Catalog rollout'
        }
        return
    }
    if (($changed -join ',') -cne 'policy' -or !$new.private_dns_enabled -or
        $new.vpc_endpoint_type -cne 'Interface' -or
        $Item.address -cnotmatch '^aws_vpc_endpoint\.workload\["(ecr\.api|ecr\.dkr|logs|secretsmanager)"\]$' -or
        $new.service_name -cne "com.amazonaws.us-east-1.$($Matches[1])") {
        throw 'Unexpected endpoint change'
    }
    if ($new.service_name -clike '*.ecr.*') {
        # The only ECR policy delta is one additional pull repository.
        $policy = ConvertFrom-Json $old.policy
        $pull = @($policy.Statement | Where-Object { $_.Action -ccontains 'ecr:BatchGetImage' })
        $base = 'arn:aws:ecr:us-east-1:020096734544:repository/stockflow'
        if ($pull.Count -ne 1 -or @($pull[0].Resource).Count -ne 1 -or
            $pull[0].Resource -cnotcontains "$base/product-catalog") { throw 'Unexpected pull scope' }
        $pull[0].Resource = @("$base/product-catalog","$base/inventory-management")
        $actual = ConvertFrom-Json $new.policy
        if ((ConvertTo-Json $policy -Depth 30 -Compress) -cne (ConvertTo-Json $actual -Depth 30 -Compress)) {
            throw 'Unexpected ECR policy'
        }
    }
    elseif ($change.after_unknown.policy -ne $true -or $null -ne $new.policy) {
        throw 'Expected the reviewed log and secret ARN expressions'
    }
}

function Confirm-InventoryCreation($Item) {
    $a = $Item.change.after
    switch -CaseSensitive ($Item.address) {
        'aws_lb.catalog_grpc[0]' {
            if ($a.internal -ne $true -or $a.load_balancer_type -cne 'network' -or
                $a.subnets.Count -ne 1 -or $a.subnets[0] -cne 'subnet-0944725740351a415') {
                throw 'Unexpected network load balancer'
            }
        }
        'aws_lb_listener.catalog_grpc[0]' {
            if ($a.protocol -cne 'TCP' -or $a.port -ne 9091 -or $a.certificate_arn -or
                $a.default_action.Count -ne 1 -or $a.default_action[0].type -cne 'forward') {
                throw 'Expected TLS passthrough'
            }
        }
        'aws_lb_target_group.catalog_grpc[0]' {
            if ($a.target_type -cne 'ip' -or $a.protocol -cne 'TCP' -or $a.port -ne 9091 -or
                !$a.health_check[0].enabled -or $a.health_check[0].protocol -cne 'TCP' -or
                $a.health_check[0].port -cne 'traffic-port') { throw 'Unexpected gRPC targets' }
        }
        'aws_route53_zone.catalog_grpc[0]' {
            if ($a.name -cne 'catalog.qa.stockflow.internal' -or $a.vpc.Count -ne 1 -or
                $a.vpc[0].vpc_id -cne 'vpc-0a41356475cb51d62') { throw 'Unexpected DNS scope' }
        }
        'aws_route53_record.catalog_grpc[0]' {
            if ($a.name -cne 'catalog.qa.stockflow.internal' -or $a.type -cne 'A' -or
                $a.alias.Count -ne 1 -or $a.records) { throw 'Expected private DNS alias' }
        }
        'aws_db_instance.inventory[0]' {
            if ($a.db_name -cne 'stockflow_inventory' -or $a.username -cne 'stockflow_inventory_admin' -or
                $a.vpc_security_group_ids.Count -ne 1 -or $a.vpc_security_group_ids[0] -cne 'sg-051f8bc0eadd76792') {
                throw 'Unexpected inventory database'
            }
        }
        'terraform_data.inventory_init[0]' {
            if ($a.input -ne (Get-FileHash -LiteralPath "$PSScriptRoot/inventory_private.py").Hash) {
                throw 'Inventory initializer changed'
            }
        }
    }
    if ($Item.type -clike 'aws_vpc_security_group_*_rule') {
        $port = if ($Item.name -cin 'inventory_https','inventory_layers','workload_https') { 443 } else { 9091 }
        if ($a.ip_protocol -cne 'tcp' -or $a.from_port -ne $port -or $a.to_port -ne $port -or
            $a.cidr_ipv4 -or $a.cidr_ipv6 -or
            (($Item.name -ceq 'inventory_layers') -ne [bool]$a.prefix_list_id)) { throw 'Unexpected SG scope' }
    }
}

function Get-QaWebAdditions {
    foreach ($type in 'apigatewayv2_api','apigatewayv2_vpc_link','apigatewayv2_stage',
        'lb','lb_listener','s3_bucket','s3_bucket_policy','s3_bucket_public_access_block','vpc_endpoint') {
        "aws_$type.web[0]"
    }
    foreach ($key in 'api','index','static') { 'aws_apigatewayv2_integration.web["{0}"]' -f $key }
    foreach ($route in 'GET /','GET /index.html','GET /assets/{file+}','GET /favicon.svg','GET /icons.svg',
        'ANY /api/catalog/{proxy+}','ANY /api/inventory/{proxy+}') {
        'aws_apigatewayv2_route.web["{0}"]' -f $route
    }
    foreach ($key in 'link','alb','s3') { 'aws_security_group.web["{0}"]' -f $key }
    foreach ($key in 'link','catalog','inventory','static') {
        'aws_vpc_security_group_egress_rule.web["{0}"]' -f $key
        'aws_vpc_security_group_ingress_rule.web["{0}"]' -f $key
    }
    foreach ($type in 'lb_target_group','lb_listener_rule') {
        "aws_$type.web_static[0]"
        foreach ($key in 'catalog','inventory') { 'aws_{0}.web_api["{1}"]' -f $type,$key }
    }
    'aws_lb_target_group_attachment.web_static[0]'
    'aws_lb_target_group_attachment.web_static[1]'
}

function Get-WebChangedFields($Change) {
    $fields = @($Change.before.PSObject.Properties.Name) + @($Change.after.PSObject.Properties.Name) +
        @($Change.after_unknown.PSObject.Properties.Name)
    foreach ($key in ($fields | Sort-Object -Unique)) {
        if (!$key) { continue }
        $old = ConvertTo-Json -InputObject $Change.before.$key -Compress -Depth 100
        $new = ConvertTo-Json -InputObject $Change.after.$key -Compress -Depth 100
        $pending = ConvertTo-Json -InputObject $Change.after_unknown.$key -Compress -Depth 100
        if ($old -cne $new -or $pending -cmatch 'true') { $key }
    }
}

function Confirm-WebServiceUpdate($Item, $GrpcArn) {
    $change = $Item.change
    $old = $change.before
    $new = $change.after
    $catalog = $Item.address -ceq 'module.catalog[0].aws_ecs_service.this'
    $name = if ($catalog) { 'product-catalog' } else { 'inventory-management' }
    $port = if ($catalog) { 8081 } else { 8082 }
    $fields = if ($catalog) { 'load_balancer' } else { 'health_check_grace_period_seconds,load_balancer' }
    if ($Item.provider_name -cne 'registry.terraform.io/hashicorp/aws' -or
        $old.id -cne "arn:aws:ecs:us-east-1:020096734544:service/stockflow-qa-cluster/$name" -or
        ((Get-WebChangedFields $change) -join ',') -cne $fields -or
        $new.name -cne $name -or $new.desired_count -ne 1 -or $new.launch_type -cne 'FARGATE' -or
        !$new.task_definition -or $new.network_configuration[0].assign_public_ip -ne $false -or
        $new.health_check_grace_period_seconds -ne 90 -or $old.load_balancer.Count -ne [int]$catalog -or
        $new.load_balancer.Count -ne ($old.load_balancer.Count + 1)) { throw 'Unexpected service change' }

    # Terraform models registrations as an unordered set. Only the new ARN is unknown.
    $ports = @()
    for ($n = 0; $n -lt $new.load_balancer.Count; $n++) {
        $binding = $new.load_balancer[$n]
        $unknown = $change.after_unknown.load_balancer[$n]
        if ($binding.container_name -cne $name -or $binding.elb_name -or $binding.advanced_configuration.Count -or
            $ports -contains $binding.container_port) { throw 'Unexpected binding' }
        $ports += $binding.container_port
        if ($binding.container_port -eq $port) {
            if ($binding.target_group_arn -or $unknown.target_group_arn -ne $true) { throw 'Expected new target' }
        }
        elseif (!$catalog -or $binding.container_port -ne 9091 -or !$GrpcArn -or
            $old.load_balancer[0].container_port -ne 9091 -or $old.load_balancer[0].container_name -cne $name -or
            $old.load_balancer[0].target_group_arn -cne $GrpcArn -or $binding.target_group_arn -cne $GrpcArn -or
            $unknown.target_group_arn) { throw 'Missing original private target' }
    }
}

function Confirm-WebCreation($Item) {
    $a = $Item.change.after
    if ($a.region -cne 'us-east-1' -or ($a.vpc_id -and $a.vpc_id -cne 'vpc-0a41356475cb51d62')) {
        throw 'Unexpected QA network or region'
    }
    if ($WebRecovery) {
        if (($Item.type -cin 'aws_s3_bucket_policy','aws_s3_bucket_public_access_block' -and $a.bucket -cne $webBucket) -or
            ($Item.type -ceq 'aws_apigatewayv2_stage' -and $a.api_id -cne 'dr9gmbwtal') -or
            ($Item.type -ceq 'aws_lb_target_group' -and $a.health_check[0].path -cne "/$webBucket/index.html") -or
            ($Item.type -ceq 'aws_lb_listener_rule' -and
                $a.transform[0].host_header_rewrite_config[0].rewrite[0].replace -cne "$webBucket.s3.us-east-1.amazonaws.com")) {
            throw 'Unexpected recovery destination'
        }
    }
    switch -CaseSensitive ($Item.type) {
        'aws_lb' {
            if ($a.internal -ne $true -or $a.load_balancer_type -cne 'application' -or $a.subnets.Count -ne 2) {
                throw 'Expected internal ALB'
            }
        }
        'aws_lb_listener' {
            if ($a.protocol -cne 'HTTP' -or $a.port -ne 80 -or $a.default_action[0].fixed_response[0].status_code -cne '404') {
                throw 'Unexpected private listener'
            }
        }
        'aws_lb_target_group' {
            $port = if ($Item.name -ceq 'web_static') { 443 } elseif ($Item.index -ceq 'catalog') { 8081 } else { 8082 }
            $health = $a.health_check[0]
            if ($a.target_type -cne 'ip' -or $a.protocol -cne 'HTTPS' -or $a.port -ne $port -or
                !$health.enabled -or $health.protocol -cne 'HTTPS' -or $health.matcher -cne '200' -or
                ($port -ne 443 -and $health.path -cne '/actuator/health/readiness')) { throw 'Unexpected target' }
        }
        'aws_s3_bucket_public_access_block' {
            if (!$a.block_public_acls -or !$a.block_public_policy -or !$a.ignore_public_acls -or
                !$a.restrict_public_buckets) { throw 'Public S3 access' }
        }
        'aws_vpc_endpoint' {
            if ($a.service_name -cne 'com.amazonaws.us-east-1.s3' -or $a.vpc_endpoint_type -cne 'Interface' -or
                $a.private_dns_enabled -ne $false -or $a.subnet_ids.Count -ne 2) { throw 'Unexpected endpoint' }
        }
        'aws_apigatewayv2_stage' {
            if ($a.name -cne '$default') { throw 'Unexpected URL prefix' }
        }
        'aws_apigatewayv2_integration' {
            $path = if ($Item.index -ceq 'index') { '/index.html' } else { '$request.path' }
            if ($a.connection_type -cne 'VPC_LINK' -or $a.integration_type -cne 'HTTP_PROXY' -or
                $a.integration_method -cne 'ANY' -or $a.request_parameters.'overwrite:path' -cne $path -or
                @($a.request_parameters.PSObject.Properties).Count -ne 1) { throw 'Unexpected proxy' }
        }
    }
    if ($Item.type -clike 'aws_vpc_security_group_*_rule') {
        $port = @{ link = 80; static = 443; catalog = 8081; inventory = 8082 }[$Item.index]
        if ($a.ip_protocol -cne 'tcp' -or $a.from_port -ne $port -or $a.to_port -ne $port -or
            $a.cidr_ipv4 -or $a.cidr_ipv6 -or $a.prefix_list_id -or
            (!$a.referenced_security_group_id -and !$Item.change.after_unknown.referenced_security_group_id)) {
            throw 'Unexpected web access'
        }
    }
}

function Get-ExtendedAdditions {
    foreach ($name in 'identity','expiration') {
        if ($QaExtended -eq 'Registry') {
            'module.container_registry.aws_ecr_repository.this["stockflow/{0}-management"]' -f $name
            'aws_ecr_lifecycle_policy.extended["stockflow/{0}-management"]' -f $name
            continue
        }
        foreach ($base in 'aws_db_instance.extended','aws_db_parameter_group.extended',
            'aws_security_group.extended_task','aws_security_group.extended_db',
            'aws_cloudwatch_log_group.extended','terraform_data.extended_init',
            'aws_vpc_security_group_ingress_rule.workload_https','aws_vpc_security_group_egress_rule.extended_https',
            'aws_vpc_security_group_egress_rule.extended_layers','aws_vpc_security_group_ingress_rule.web',
            'aws_vpc_security_group_egress_rule.web','aws_lb_target_group.web_api','aws_lb_listener_rule.web_api') {
            '{0}["{1}"]' -f $base,$name
        }
        foreach ($suffix in 'app','flyway','tls') {
            'aws_secretsmanager_secret.extended["{0}/{1}"]' -f $name,$suffix
        }
        'module.extended["{0}"].aws_ecs_task_definition.this' -f $name
        'module.extended["{0}"].aws_ecs_service.this' -f $name
    }
    if ($QaExtended -eq 'Services') {
        foreach ($link in 'identity-db','expiration-db','expiration-grpc') {
            'aws_vpc_security_group_ingress_rule.extended["{0}"]' -f $link
            'aws_vpc_security_group_egress_rule.extended["{0}"]' -f $link
        }
        'aws_lb_listener_rule.expiration_batches[0]'
        foreach ($key in 'POST /api/identity/register','POST /api/identity/login','GET /api/identity/me',
            'GET /api/expiration/batches','POST /api/expiration/batches','GET /api/expiration/batches/{id}',
            'PUT /api/expiration/batches/{id}','POST /api/expiration/batches/{id}/close',
            'GET /api/expiration/summary','GET /api/expiration/settings','PUT /api/expiration/settings') {
            'aws_apigatewayv2_route.extended["' + $key + '"]'
        }
    }
}

function Confirm-ExtendedUpdate($Item) {
    $change = $Item.change
    $new = $change.after
    if (((Get-WebChangedFields $change) -join ',') -cne 'policy' -or
        $new.service_name -cne "com.amazonaws.us-east-1.$($Item.index)" -or
        $new.vpc_endpoint_type -cne 'Interface' -or !$new.private_dns_enabled) {
        throw 'Only private endpoint policy expansion is allowed'
    }
    if ($Item.index -in 'logs','secretsmanager') {
        # Exact new log and secret ARNs are not available before creation.
        if (!$change.after_unknown.policy -or $null -ne $new.policy) { throw 'Unexpected endpoint policy' }
        return
    }
    $policy = ConvertFrom-Json $change.before.policy
    $pull = @($policy.Statement | Where-Object { $_.Action -ccontains 'ecr:BatchGetImage' })
    $prefix = 'arn:aws:ecr:us-east-1:020096734544:repository/stockflow'
    if ($pull.Count -ne 1 -or $pull[0].Resource.Count -ne 2 -or
        $pull[0].Resource -cnotcontains "$prefix/product-catalog" -or
        $pull[0].Resource -cnotcontains "$prefix/inventory-management") { throw 'Unexpected registry baseline' }
    $pull[0].Resource += @("$prefix/expiration-management","$prefix/identity-management")
    $actual = ConvertFrom-Json $new.policy
    if ((ConvertTo-Json $policy -Depth 30 -Compress) -cne (ConvertTo-Json $actual -Depth 30 -Compress)) {
        throw 'Unexpected ECR permissions'
    }
}

function Confirm-ExtendedCreation($Item) {
    $a = $Item.change.after
    switch ($Item.type) {
        'aws_ecr_repository' {
            if ($a.name -cne $Item.index -or $a.image_tag_mutability -cne 'IMMUTABLE' -or $a.force_delete -or
                !$a.image_scanning_configuration[0].scan_on_push -or
                $a.encryption_configuration[0].encryption_type -cne 'AES256') { throw 'Unexpected repository' }
        }
        'aws_ecr_lifecycle_policy' {
            $rules = (ConvertFrom-Json $a.policy).rules
            if ($rules.Count -ne 1 -or $rules[0].selection.tagStatus -cne 'untagged' -or
                $rules[0].selection.countType -cne 'sinceImagePushed' -or $rules[0].selection.countUnit -cne 'days' -or
                $rules[0].selection.countNumber -ne 30 -or $rules[0].action.type -cne 'expire') { throw 'Unexpected retention' }
        }
        'terraform_data' {
            if ($a.input -ne (Get-FileHash -LiteralPath "$PSScriptRoot/extended_private.py" -Algorithm SHA256).Hash) {
                throw 'Initializer checksum mismatch'
            }
        }
        'aws_lb_target_group' {
            if ($a.protocol -cne 'HTTPS' -or $a.target_type -cne 'ip' -or
                $a.health_check[0].path -cne '/actuator/health/readiness' -or
                $a.port -ne @{ identity = 8083; expiration = 8084 }[$Item.index]) { throw 'Unexpected HTTPS target' }
        }
        'aws_apigatewayv2_route' {
            if ($a.api_id -cne 'dr9gmbwtal' -or $a.route_key -cne $Item.index -or
                $a.target -cne "integrations/$apiIntegration") { throw 'Unexpected API target' }
        }
    }
    if ($Item.type -like 'aws_vpc_security_group_*_rule') {
        $port = switch ($Item.index) {
            'expiration-grpc' { 9091 }
            'identity-db' { 5432 }
            'expiration-db' { 5432 }
            default { if ($Item.name -eq 'web') { @{ identity = 8083; expiration = 8084 }[$Item.index] } else { 443 } }
        }
        if ($a.ip_protocol -cne 'tcp' -or $a.from_port -ne $port -or $a.to_port -ne $port -or
            $a.cidr_ipv4 -or $a.cidr_ipv6 -or (($Item.name -ceq 'extended_layers') -ne [bool]$a.prefix_list_id)) {
            throw 'Unexpected network rule'
        }
    }
}

function Confirm-Preservation($Plan) {
    $expectedCreates = @()
    $expectedUpdates = @()
    $updated = @()
    $initializerReplacements = 0
    if ($QaExtended) {
        $script:reason = 'unexpected STF-41 scope or QA baseline'
        if ($QaEcsFoundation -or $QaCatalog -or $QaInventory -or $QaWeb -or $InventoryRecovery -or $WebRecovery -or
            $ExpectedImports.Count -or $ExpectedMoves.Count -or $ExpectedNewOutputs.Count -or $ExtendedBaselineCount -le 0 -or
            !$Plan.variables.extended_registry_enabled.value -or !$Plan.variables.web_enabled.value -or
            !$Plan.variables.catalog.value.online -or !$Plan.variables.inventory.value.online -or
            $Plan.variables.catalog.value.approved_image_digest -cne 'sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a' -or
            $Plan.variables.web_bucket_name.value -cne 'stockflow-qa-web-b28d3122d5824b5837f3c1b043' -or
            $Plan.output_changes.web_url.after -cne 'https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com' -or
            (($QaExtended -eq 'Services') -ne [bool]$Plan.variables.extended.value)) { throw 'Wrong QA release' }
        $expectedCreates = @(Get-ExtendedAdditions)
        if ($QaExtended -eq 'Services') {
            $api = $Plan.resource_changes | Where-Object address -CEQ 'aws_apigatewayv2_integration.web["api"]'
            $apiIntegration = $api.change.before.id
            if (!$apiIntegration -or !$Plan.variables.extended.value.academy_allows_labrole) { throw 'Wrong API or role' }
            $expectedUpdates = @('aws_vpc_endpoint.workload["ecr.api"]','aws_vpc_endpoint.workload["ecr.dkr"]',
                'aws_vpc_endpoint.workload["logs"]','aws_vpc_endpoint.workload["secretsmanager"]')
        }
    }
    elseif ($ExtendedBaselineCount -or $ReviewedExtendedPlanSha256) { throw 'Extended mode required' }
    if ($WebRecovery -and !$QaWeb) { throw 'Web mode required for recovery' }
    if ($QaWeb) {
        $script:reason = 'conflicting web scope or incorrect QA inputs'
        if ($QaInventory -or $InventoryRecovery -or $QaCatalog -or $QaEcsFoundation -or $ApprovedCatalogDigest -or
            $ExpectedImports.Count -or $ExpectedMoves.Count -or $ExpectedNewOutputs.Count -or
            $Plan.variables.web_enabled.value -ne $true -or $Plan.variables.inventory.value.online -ne $true -or
            $Plan.variables.catalog.value.online -ne $true -or !$Plan.variables.catalog.value.academy_allows_labrole -or
            $Plan.variables.catalog.value.approved_image_digest -cne 'sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a') {
            throw 'Unexpected web baseline'
        }
        if ($WebRecovery) {
            $webBucket = 'stockflow-qa-web-b28d3122d5824b5837f3c1b043'
            $forgotBucket = $false
            if ($Plan.variables.web_bucket_name.value -cne $webBucket -or
                $Plan.output_changes.web_bucket.after -cne $webBucket -or
                $Plan.output_changes.web_url.after -cne 'https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com') {
                throw 'Wrong external bucket or API'
            }
            $expectedCreates = @(
                'aws_apigatewayv2_stage.web[0]', 'aws_lb_listener_rule.web_static[0]',
                'aws_lb_target_group.web_static[0]', 'aws_lb_target_group_attachment.web_static[0]',
                'aws_lb_target_group_attachment.web_static[1]', 'aws_vpc_endpoint.web[0]',
                'aws_s3_bucket_policy.web[0]', 'aws_s3_bucket_public_access_block.web[0]'
            )
            $ExpectedNewOutputs = @('web_bucket')
            $expectedUnchanged = 108
        }
        else {
            $expectedCreates = @(Get-QaWebAdditions)
            $expectedUpdates = @('module.catalog[0].aws_ecs_service.this', 'module.inventory[0].aws_ecs_service.this')
            $ExpectedNewOutputs = @('web_bucket','web_url')
            $expectedUnchanged = 77
        }
        $grpc = $Plan.resource_changes | Where-Object address -CEQ 'aws_lb_target_group.catalog_grpc[0]'
        $grpcArn = $grpc.change.before.arn
        if (!$grpcArn -or $grpc.change.after.port -ne 9091 -or $grpc.change.after.protocol -cne 'TCP') {
            throw 'Unexpected gRPC target'
        }
        $webReads = @()
    }
    elseif ($ReviewedWebPlanSha256) { throw 'Web mode required' }
    if ($InventoryRecovery -and !$QaInventory) { throw 'Inventory mode required for recovery' }
    if ($QaInventory) {
        $script:reason = 'unexpected Inventory release or baseline'
        if ($QaCatalog -or $QaEcsFoundation -or $ApprovedCatalogDigest -or $ExpectedImports.Count -or
            $ExpectedMoves.Count -or $ExpectedNewOutputs.Count -or $InventoryBaselineCount -le 0 -or
            $Plan.variables.catalog.value.approved_image_digest -cne 'sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a' -or
            $Plan.variables.catalog.value.online -ne $true -or !$Plan.variables.catalog.value.academy_allows_labrole -or
            $Plan.variables.inventory.value.online -ne $true) { throw 'Wrong Inventory inputs' }
        if ($InventoryRecovery) {
            $expectedCreates = @('module.inventory[0].aws_ecs_task_definition.this',
                'module.inventory[0].aws_ecs_service.this')
        }
        else {
            $expectedCreates = @(Get-QaInventoryAdditions)
            $expectedUpdates = @('module.catalog[0].aws_ecs_service.this',
                'aws_vpc_endpoint.workload["ecr.api"]', 'aws_vpc_endpoint.workload["ecr.dkr"]',
                'aws_vpc_endpoint.workload["logs"]', 'aws_vpc_endpoint.workload["secretsmanager"]')
            $ExpectedNewOutputs = @('inventory_database','inventory_service')
        }
    }
    elseif ($ReviewedInventoryPlanSha256 -or $InventoryBaselineCount) { throw 'Inventory mode required' }
    if ($ApprovedCatalogDigest -and $QaCatalog -ne 'Deployment') {
        throw 'Unexpected catalog release'
    }
    if ($QaCatalog) {
        if ($QaEcsFoundation -or $ExpectedImports.Count -or $ExpectedMoves.Count -or $ExpectedNewOutputs.Count) {
            throw 'Conflicting catalog expectations'
        }
        $expectedCreates = @(Get-QaCatalogAdditions)
        $ExpectedNewOutputs = @('catalog_database')
        if ($QaCatalog -eq 'Deployment') {
            $release = $Plan.variables.catalog.value
            if ($ApprovedCatalogDigest -cnotmatch '^sha256:[0-9a-f]{64}$' -or
                $release.approved_image_digest -cne $ApprovedCatalogDigest -or
                $release.academy_allows_labrole -isnot [bool] -or !$release.academy_allows_labrole) {
                throw 'Missing reviewed release or execution role permission'
            }
            $ExpectedNewOutputs += 'catalog_service'
        }
    }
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
            # Never relax the complete drift fingerprint check below.
            if ($WebRecovery -and $entry.type -cne 'aws_db_instance') {
                # Post-apply fields on the existing routes, targets and SGs. The
                # reviewed digest below also binds the exact before/after values.
                $fields = switch -CaseSensitive -Regex ($entry.address) {
                    '^aws_apigatewayv2_integration\.web\[' { 'request_templates' }
                    '^aws_apigatewayv2_route\.web\['       { 'authorization_scopes,request_models' }
                    '^aws_lb_target_group\.web_api\["(catalog|inventory)"\]$' { 'load_balancer_arns' }
                    '^aws_security_group\.web\["alb"\]$'  { 'egress,ingress' }
                    '^aws_security_group\.web\["link"\]$' { 'egress' }
                    '^aws_security_group\.web\["s3"\]$'   { 'ingress' }
                    '^module\.ecs_foundation\.aws_security_group\.this\["(catalog|inventory)"\]$' { 'ingress' }
                    '^module\.catalog\[0\]\.aws_ecs_service\.this$' { 'load_balancer' }
                    default { throw 'Unexpected recovery drift address' }
                }
                if (((Get-WebChangedFields $entry.change) -join ',') -cne $fields) { throw 'Unexpected recovery drift' }
                continue
            }
            if ($QaWeb -and ($entry.address -cnotin 'aws_db_instance.catalog[0]','aws_db_instance.inventory[0]' -or
                ((Get-WebChangedFields $entry.change) -join ',') -cne 'latest_restorable_time' -or
                [DateTimeOffset]$entry.change.after.latest_restorable_time -le
                [DateTimeOffset]$entry.change.before.latest_restorable_time)) { throw 'Unexpected web drift' }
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
            if ($QaExtended -eq 'Services' -and $check.status -ceq 'unknown' -and
                $check.address.kind -ceq 'var' -and $check.address.to_display -ceq 'module.extended.var.secret_refs' -and
                $check.instances.Count -eq 2 -and
                (($check.instances | ForEach-Object { $_.address.to_display } | Sort-Object -Unique) -join ',') -ceq
                    'module.extended["expiration"].var.secret_refs,module.extended["identity"].var.secret_refs' -and
                !($check.instances | Where-Object status -CNE 'unknown')) { continue }
            # Secrets Manager appends a random suffix when creating each ARN.
            # The module validates those references before registering the task.
            $workload = if ($QaInventory) { 'inventory' } else { 'catalog' }
            if (!$InventoryRecovery -and ($QaCatalog -eq 'Deployment' -or $QaInventory) -and $check.status -ceq 'unknown' -and
                $check.address.kind -ceq 'var' -and
                $check.address.to_display -ceq "module.$workload.var.secret_refs" -and
                $check.instances.Count -eq 1 -and $check.instances[0].status -ceq 'unknown' -and
                $check.instances[0].address.to_display -ceq "module.$workload[0].var.secret_refs") {
                "Only $workload secret ARN validation is pending creation of the secrets."
                continue
            }
            if ($check.status -cne 'pass') { throw 'Unresolved checks' }
        }
    }

    $addresses = @()
    $created = @()
    $unchanged = 0
    $imports = @()
    $moves = @()
    foreach ($item in $Plan.resource_changes) {
        $script:reason = 'invalid resource or unexpected resource action'
        $change = $item.change
        if ($item -isnot [pscustomobject] -or !(Test-Address $item.address) -or
            $addresses -ccontains $item.address -or $item.deposed -or
            $item.mode -isnot [string] -or $item.mode -cnotin 'managed', 'data' -or
            $change -isnot [pscustomobject] -or $change.actions -isnot [array] -or
            $change.actions[0] -isnot [string]) {
            throw 'Invalid resource'
        }
        $addresses += $item.address
        $moving = $null -ne $item.PSObject.Properties['previous_address']
        $importing = $null -ne $change.PSObject.Properties['importing']
        if ($InventoryRecovery -and $item.address -ceq 'terraform_data.inventory_init[0]') {
            $script:reason = 'unexpected Inventory initializer replacement'
            if ($moving -or $importing -or $item.mode -cne 'managed' -or $item.type -cne 'terraform_data' -or
                $item.provider_name -cne 'terraform.io/builtin/terraform' -or
                $item.action_reason -cne 'replace_because_tainted' -or
                $change.actions.Count -ne 2 -or $change.actions[0] -cne 'create' -or
                $change.actions[1] -cne 'delete' -or !$change.before.id -or
                $change.before.triggers_replace.Count -ne 2 -or
                (ConvertTo-Json -InputObject $change.before.triggers_replace -Compress -Depth 10) -cne
                (ConvertTo-Json -InputObject $change.after.triggers_replace -Compress -Depth 10)) {
                throw 'Only the tainted local initializer may be replaced'
            }
            Confirm-InventoryCreation $item
            $initializerReplacements++
            continue
        }
        if ($change.actions.Count -ne 1) { throw 'Replacement rejected' }
        if ($WebRecovery -and $change.actions[0] -ceq 'forget') {
            $script:reason = 'unexpected removal from state'
            if ($moving -or $importing -or $forgotBucket -or $item.mode -cne 'managed' -or
                $item.address -cne 'aws_s3_bucket.web[0]' -or $item.type -cne 'aws_s3_bucket' -or
                $item.provider_name -cne 'registry.terraform.io/hashicorp/aws' -or
                $change.before.id -cne $webBucket -or $change.before.bucket -cne $webBucket -or
                $change.before.region -cne 'us-east-1' -or $null -ne $change.after) {
                throw 'Only the existing QA web bucket may leave management'
            }
            $forgotBucket = $true
            continue
        }
        if ($item.mode -ceq 'data') {
            if ($moving -or $importing -or $change.actions[0] -cnotin 'read', 'no-op') {
                throw 'Unexpected data action'
            }
            if ($QaExtended -and $change.actions[0] -ceq 'update') {
            $script:reason = 'unexpected change to existing QA resources'
            if ($moving -or $importing -or $expectedUpdates -cnotcontains $item.address) { throw 'Unexpected update' }
            Confirm-ExtendedUpdate $item
            $updated += $item.address
            continue
        }
        if ($QaWeb -and $change.actions[0] -ceq 'read') {
                if ($item.address -cnotin 'data.aws_network_interface.web_static[0]','data.aws_network_interface.web_static[1]') {
                    throw 'Unexpected data read'
                }
                $webReads += $item.address
            }
            continue
        }
        if ($QaExtended -and $change.actions[0] -ceq 'update') {
            $script:reason = 'unexpected change to existing QA resources'
            if ($moving -or $importing -or $expectedUpdates -cnotcontains $item.address) { throw 'Unexpected update' }
            Confirm-ExtendedUpdate $item
            $updated += $item.address
            continue
        }
        if ($QaWeb -and $change.actions[0] -ceq 'update') {
            $script:reason = 'unexpected web service update'
            if ($moving -or $importing -or $expectedUpdates -cnotcontains $item.address) { throw 'Unexpected update' }
            Confirm-WebServiceUpdate $item $grpcArn
            $updated += $item.address
            continue
        }
        if ($QaInventory -and $change.actions[0] -ceq 'update') {
            $script:reason = 'unapproved Inventory update'
            if ($moving -or $importing -or $expectedUpdates -cnotcontains $item.address) {
                throw 'Unexpected update'
            }
            Confirm-InventoryUpdate $item
            $updated += $item.address
            continue
        }
        if ($change.actions[0] -ceq 'create') {
            $provider = 'registry.terraform.io/hashicorp/aws'
            if (($QaExtended -and $item.type -ceq 'terraform_data') -or
                ($QaCatalog -eq 'Deployment' -and $item.address -ceq 'terraform_data.catalog_init[0]') -or
                ($QaInventory -and $item.address -ceq 'terraform_data.inventory_init[0]')) {
                $provider = 'terraform.io/builtin/terraform'
            }
            if ($moving -or $importing -or $expectedCreates -cnotcontains $item.address -or
                $null -ne $change.before -or $change.after -isnot [pscustomobject] -or
                $item.provider_name -cne $provider) {
                throw 'Unapproved creation'
            }
            if ($QaExtended) {
                $script:reason = 'unexpected STF-41 creation settings'
                Confirm-ExtendedCreation $item
            }
            if ($QaInventory) { Confirm-InventoryCreation $item }
            if ($QaWeb) {
                $script:reason = 'unexpected web creation settings'
                Confirm-WebCreation $item
            }
            $globalDns = $QaInventory -and $item.address -cin 'aws_route53_zone.catalog_grpc[0]','aws_route53_record.catalog_grpc[0]'
            if (($QaCatalog -or $QaInventory -or $QaExtended) -and !$globalDns -and $provider -eq 'registry.terraform.io/hashicorp/aws' -and
                $change.after.region -cne 'us-east-1') { throw 'Unexpected region' }
            if (($QaExtended -and $item.type -ceq 'aws_db_instance') -or
                (($QaCatalog -or $QaInventory) -and $item.address -cin 'aws_db_instance.catalog[0]','aws_db_instance.inventory[0]')) {
                $db = $change.after
                if ($db.engine -cne 'postgres' -or $db.engine_version -cne '17' -or
                    $db.instance_class -cne 'db.t4g.micro' -or $db.allocated_storage -ne 20 -or
                    $db.storage_type -cne 'gp2' -or $db.monitoring_interval -ne 0 -or $db.monitoring_role_arn -or
                    $db.publicly_accessible -ne $false -or !$db.storage_encrypted -or
                    !$db.deletion_protection -or !$db.manage_master_user_password -or $db.password) {
                    throw 'Unexpected database configuration'
                }
            }
            if (($QaExtended -and $item.type -ceq 'aws_ecs_task_definition') -or
                (($QaCatalog -or $QaInventory) -and $item.address -cin 'module.catalog[0].aws_ecs_task_definition.this','module.inventory[0].aws_ecs_task_definition.this')) {
                if ($InventoryRecovery) {
                    $containers = @(ConvertFrom-Json -InputObject $change.after.container_definitions)
                    $image = '020096734544.dkr.ecr.us-east-1.amazonaws.com/stockflow/inventory-management@sha256:b4732cc09c46a50b98bb3f9f86615bbd531c9bdbf1a62d8a2a9ce70ca1a1aae5'
                    if ($containers.Count -ne 1 -or $containers[0].image -cne $image -or
                        $containers[0].name -cne 'inventory-management' -or
                        ($containers[0].secrets.valueFrom -like '*rds!db-*')) { throw 'Unexpected Inventory image or credentials' }
                }
                if ($change.after.task_role_arn -or $change.after_unknown.task_role_arn -or
                    $change.after.cpu -cne '512' -or $change.after.memory -cne '1024' -or
                    $change.after.network_mode -cne 'awsvpc' -or
                    $change.after.execution_role_arn -cne 'arn:aws:iam::020096734544:role/LabRole') {
                    throw 'Unexpected role delegation'
                }
            }
            if (($QaExtended -and $item.type -ceq 'aws_ecs_service') -or
                (($QaCatalog -or $QaInventory) -and $item.address -cin 'module.catalog[0].aws_ecs_service.this','module.inventory[0].aws_ecs_service.this')) {
                $service = $change.after
                if ($service.desired_count -ne 1 -or $service.launch_type -cne 'FARGATE' -or
                    $service.enable_execute_command -ne $false -or $service.network_configuration.Count -ne 1 -or
                    $service.network_configuration[0].assign_public_ip -ne $false) {
                    throw 'Unexpected service configuration'
                }
            }
            $created += $item.address
            continue
        }
        if ($change.actions[0] -cne 'no-op' -or ($moving -and $importing)) {
            throw 'Non-preserving operation'
        }
        $unchanged++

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
    if ($QaWeb -and ($unchanged -ne $expectedUnchanged -or $updated.Count -ne $expectedUpdates.Count -or
        $webReads.Count -ne 2 -or ($WebRecovery -and !$forgotBucket))) {
        $script:reason = 'incomplete QA web baseline'
        throw 'Unexpected web plan'
    }
    if ($QaExtended -and ($updated.Count -ne $expectedUpdates.Count -or
        ($updated.Count + $unchanged) -ne $ExtendedBaselineCount)) { throw 'Incomplete extended baseline' }
    if ($InventoryRecovery -and $initializerReplacements -ne 1) { throw 'Missing initializer recovery' }
    if ($QaInventory -and ($updated.Count -ne $expectedUpdates.Count -or
        ($unchanged + $updated.Count + $initializerReplacements) -ne $InventoryBaselineCount)) { throw 'Incomplete Inventory baseline' }
    if ($QaCatalog -and $unchanged -ne 36) { throw 'Unexpected QA baseline' }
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
            if ($QaExtended -eq 'Registry' -and $actions[0] -ceq 'update' -and
                $output.Name -cin 'ecr_repository_names','ecr_repository_arns','ecr_repository_urls' -and
                !$output.Value.after_sensitive) {
                foreach ($key in 'stockflow/product-catalog','stockflow/inventory-management') {
                    if (!$output.Value.before.$key -or $output.Value.before.$key -cne $output.Value.after.$key) {
                        throw 'Existing repository output changed'
                    }
                }
                continue
            }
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
    if ($InventoryRecovery) { 'Only the tainted terraform_data.inventory_init[0] local marker is replaced.' }
    if ($WebRecovery) { 'Only aws_s3_bucket.web[0] will leave state. The existing QA bucket is retained.' }
    "Preservation passed. Resources inspected $($addresses.Count), creates $($created.Count), updates $($updated.Count), imports $($imports.Count), moves $($moves.Count), new outputs $($added.Count). Separate approval required."
}

try {
    if (!(Test-Path -LiteralPath $PlanPath -PathType Leaf)) { throw 'Missing file' }
    $path = (Get-Item -LiteralPath $PlanPath).FullName
    if ($QaWeb) {
        $reason = 'missing or different reviewed web plan'
        if ($ReviewedWebPlanSha256 -notmatch '^[A-Fa-f0-9]{64}$' -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $ReviewedWebPlanSha256) {
            throw 'Web plan mismatch'
        }
    }
    if ($QaInventory) {
        $reason = 'missing or different reviewed Inventory plan'
        if ($ReviewedInventoryPlanSha256 -notmatch '^[A-Fa-f0-9]{64}$' -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $ReviewedInventoryPlanSha256) {
            throw 'Inventory plan mismatch'
        }
    }
    if ($QaExtended) {
        $reason = 'missing or different reviewed STF-41 plan'
        if ($ReviewedExtendedPlanSha256 -notmatch '^[A-Fa-f0-9]{64}$' -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $ReviewedExtendedPlanSha256) {
            throw 'Extended plan mismatch'
        }
    }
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
