# The private subnets reach AWS only through these endpoints, each limited to what the tasks need.
locals {
  ecr_pull = [
    { Action = ["ecr:GetAuthorizationToken"], Resource = ["*"] },
    {
      Action   = ["ecr:BatchCheckLayerAvailability", "ecr:GetDownloadUrlForLayer", "ecr:BatchGetImage"]
      Resource = [for repository in aws_ecr_repository.service : repository.arn]
    }
  ]

  endpoint_permissions = {
    "ecr.api" = local.ecr_pull
    "ecr.dkr" = local.ecr_pull
    logs = [{
      Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
      Resource = [for key, group in aws_cloudwatch_log_group.service : "${group.arn}:log-stream:ecs/${var.services[key].name}/*"]
    }]
    # The owner passwords are only for the initialization task of each database.
    secretsmanager = [{
      Action = ["secretsmanager:GetSecretValue"]
      Resource = concat(
        [for secret in aws_secretsmanager_secret.this : secret.arn],
        [for database in aws_db_instance.service : database.master_user_secret[0].secret_arn]
      )
    }]
  }
}

resource "aws_vpc_endpoint" "workload" {
  for_each = toset(["ecr.api", "ecr.dkr", "logs", "secretsmanager"])

  vpc_id              = module.networking.vpc_id
  service_name        = "com.amazonaws.${local.region}.${each.key}"
  vpc_endpoint_type   = "Interface"
  private_dns_enabled = true
  security_group_ids  = [aws_security_group.endpoints.id]
  subnet_ids          = [aws_subnet.private["application-${local.zone}"].id]
  tags                = merge(local.tags, { Name = "${local.prefix}-${each.key}" })

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [for permission in local.endpoint_permissions[each.key] : merge(permission, {
      Effect    = "Allow"
      Principal = "*"
      Condition = { ArnEquals = { "aws:PrincipalArn" = local.lab_role } }
    })]
  })
}

resource "aws_vpc_endpoint" "layers" {
  vpc_id            = module.networking.vpc_id
  service_name      = "com.amazonaws.${local.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.private["application"].id]
  tags              = merge(local.tags, { Name = "${local.prefix}-ecr-layers" })

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = "*"
      Action    = "s3:GetObject"
      Resource  = "arn:aws:s3:::prod-${local.region}-starport-layer-bucket/*"
    }]
  })
}
