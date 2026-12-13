# One shared endpoint per service and a free S3 gateway for ECR layers.
# Interface DNS affects the whole VPC, including the existing web host.
locals {
  workloads_enabled = local.catalog_enabled || local.inventory_enabled
  endpoint_services = (local.catalog_online || local.inventory_online) ? toset(["ecr.api", "ecr.dkr", "logs", "secretsmanager"]) : toset([])
  endpoint_tags     = merge(local.common_tags, { Ticket = "STF-32" })
}

resource "aws_security_group" "workload_endpoints" {
  count       = local.workloads_enabled ? 1 : 0
  name        = "stockflow-qa-workload-endpoints"
  description = "TLS to shared QA service endpoints"
  vpc_id      = module.networking.vpc_id
  tags        = local.endpoint_tags
}

resource "aws_vpc_security_group_ingress_rule" "workload_https" {
  for_each = merge(
    local.workloads_enabled ? { web = module.security.security_group_id } : {},
    local.catalog_enabled ? { catalog = local.catalog_sgs.catalog } : {},
    local.inventory_enabled ? { inventory = local.inventory_sgs.inventory } : {},
    { for name, group in aws_security_group.extended_task : name => group.id }
  )

  security_group_id            = aws_security_group.workload_endpoints[0].id
  referenced_security_group_id = each.value
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  tags                         = local.endpoint_tags
}

resource "aws_vpc_security_group_egress_rule" "catalog_https" {
  count                        = local.catalog_enabled ? 1 : 0
  security_group_id            = local.catalog_sgs.catalog
  referenced_security_group_id = aws_security_group.workload_endpoints[0].id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  tags                         = local.catalog_tags
}

resource "aws_vpc_security_group_egress_rule" "inventory_https" {
  count                        = local.inventory_enabled ? 1 : 0
  security_group_id            = local.inventory_sgs.inventory
  referenced_security_group_id = aws_security_group.workload_endpoints[0].id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  tags                         = local.inventory_tags
}

resource "aws_vpc_endpoint" "workload" {
  for_each = local.endpoint_services

  vpc_id              = module.networking.vpc_id
  service_name        = "com.amazonaws.${var.aws_region}.${each.key}"
  vpc_endpoint_type   = "Interface"
  private_dns_enabled = true
  security_group_ids  = [aws_security_group.workload_endpoints[0].id]
  subnet_ids          = [local.catalog_subnet]
  tags                = merge(local.endpoint_tags, { Name = "stockflow-qa-${each.key}" })

  # Preserve IAM-authorized calls from the existing EC2 instance. Restrict tasks
  # to the shared execution role and the actions needed by the Fargate agent.
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([{
      Effect    = "Allow"
      Principal = "*"
      Action    = "*"
      Resource  = "*"
      Condition = { IpAddress = { "aws:VpcSourceIp" = "${module.compute.private_ip}/32" } }
      }], [for permission in local.endpoint_permissions[each.key] : merge(permission, {
        Effect    = "Allow"
        Principal = "*"
        Condition = { ArnEquals = { "aws:PrincipalArn" = local.catalog_role } }
    })])
  })

  depends_on = [aws_vpc_security_group_ingress_rule.workload_https]
}

locals {
  ecr_pull = [
    { Action = ["ecr:GetAuthorizationToken"], Resource = ["*"] },
    {
      Action = ["ecr:BatchCheckLayerAvailability", "ecr:GetDownloadUrlForLayer", "ecr:BatchGetImage"]
      Resource = concat(
        [module.container_registry.repository_arns[local.catalog_repo]],
        local.inventory_enabled ? [module.container_registry.repository_arns[local.inventory_repo]] : [],
        [for service in local.extended_services : module.container_registry.repository_arns[service.repository]]
      )
    }
  ]
  endpoint_permissions = {
    "ecr.api" = local.ecr_pull
    "ecr.dkr" = local.ecr_pull
    logs = [{
      Action = ["logs:CreateLogStream", "logs:PutLogEvents"]
      Resource = concat(
        [for group in aws_cloudwatch_log_group.catalog : "${group.arn}:log-stream:ecs/product-catalog/*"],
        [for group in aws_cloudwatch_log_group.inventory : "${group.arn}:log-stream:ecs/inventory-management/*"],
        [for name, group in aws_cloudwatch_log_group.extended : "${group.arn}:log-stream:ecs/${local.extended_services[name].service}/*"]
      )
    }]
    secretsmanager = [{
      Action = ["secretsmanager:GetSecretValue"]
      # Only the one-off initializer receives the RDS owner password.
      Resource = concat(
        [for s in aws_secretsmanager_secret.catalog : s.arn],
        [for db in aws_db_instance.catalog : db.master_user_secret[0].secret_arn],
        [for s in aws_secretsmanager_secret.inventory : s.arn],
        [for db in aws_db_instance.inventory : db.master_user_secret[0].secret_arn],
        [for s in aws_secretsmanager_secret.extended : s.arn],
        [for db in aws_db_instance.extended : db.master_user_secret[0].secret_arn]
      )
    }]
  }
}

resource "aws_vpc_endpoint" "layers" {
  count             = local.workloads_enabled ? 1 : 0
  vpc_id            = module.networking.vpc_id
  service_name      = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [module.ecs_foundation.route_table_ids.application]
  tags              = merge(local.endpoint_tags, { Name = "stockflow-qa-ecr-layers" })

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = "*"
      Action    = "s3:GetObject"
      Resource  = "arn:aws:s3:::prod-${var.aws_region}-starport-layer-bucket/*"
    }]
  })
}

resource "aws_vpc_security_group_egress_rule" "catalog_layers" {
  count             = local.catalog_enabled ? 1 : 0
  security_group_id = local.catalog_sgs.catalog
  prefix_list_id    = aws_vpc_endpoint.layers[0].prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  tags              = local.catalog_tags
}

# All repositories use the same regional ECR layer bucket and gateway.
resource "aws_vpc_security_group_egress_rule" "inventory_layers" {
  count             = local.inventory_enabled ? 1 : 0
  security_group_id = local.inventory_sgs.inventory
  prefix_list_id    = aws_vpc_endpoint.layers[0].prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  tags              = local.inventory_tags
}
