# Null keeps the foundation alone. An empty object previews the prerequisites.
# Only the reviewed executable digest can enable the task definition and service.
variable "catalog" {
  type = object({
    online                 = optional(bool, true)
    approved_image_digest  = optional(string)
    academy_allows_labrole = optional(bool, false)
  })
  description = "QA catalog deployment. Supply only a reviewed linux/amd64 digest and confirmed execution-role permission."
  default     = null

  validation {
    condition = var.catalog == null ? true : (
      var.aws_region == "us-east-1" && local.environment == "qa" &&
      var.project_name == "stockflow" && terraform.workspace == "default"
    )
    error_message = "Catalog requires the QA default workspace in us-east-1."
  }

  validation {
    condition = try(var.catalog.approved_image_digest, null) == null ? true : (
      var.catalog.academy_allows_labrole &&
      can(regex("^sha256:[0-9a-f]{64}$", var.catalog.approved_image_digest)) &&
      !contains([
        # Old runtime and USN-9787-1 affected release (indexes and executables).
        "sha256:67c0f2ee8c43812c490b78a1748647439b44c228382d1680d977852eb0f8d8e5",
        "sha256:5268d010a9d95ed57577d131864e476da4298b9ad38632c05295d92315a68d92",
        "sha256:13196915d7246517e68f54e9d2e55d9fdf8e11ea2bcb827eb7daf6e56ac11840",
        "sha256:f389131ece2686020268c4d374ea68b37b756807e8743a1d8134f7701bc80213"
      ], var.catalog.approved_image_digest)
    )
    error_message = "A new approved executable digest and Academy permission for the execution role are required."
  }
}

locals {
  catalog_enabled = var.catalog != null
  catalog_online  = try(var.catalog.online, false)
  catalog_digest  = try(var.catalog.approved_image_digest, null)
  catalog_deploy  = local.catalog_digest != null
  catalog_name    = "stockflow-qa-product-catalog"
  catalog_tags    = merge(local.common_tags, { Service = "product-catalog", Ticket = "STF-32" })
  catalog_sgs     = module.ecs_foundation.security_group_ids
  catalog_repo    = "stockflow/product-catalog"
  catalog_role    = "arn:aws:iam::020096734544:role/LabRole"
  catalog_zone    = "use1-az5"
  catalog_subnet  = module.ecs_foundation.application_subnet_ids[local.catalog_zone]
}

data "aws_ecr_image" "catalog" {
  count           = local.catalog_deploy ? 1 : 0
  registry_id     = local.aws_account_ids.qa
  repository_name = module.container_registry.repository_names[local.catalog_repo]
  image_digest    = local.catalog_digest
}

resource "aws_cloudwatch_log_group" "catalog" {
  count             = local.catalog_enabled ? 1 : 0
  name              = "/stockflow/qa/product-catalog"
  retention_in_days = 1
  tags              = local.catalog_tags
}

module "catalog" {
  count  = local.catalog_deploy ? 1 : 0
  source = "../../modules/compute/ecs-workload"

  cluster_arn        = module.ecs_foundation.cluster_arn
  name               = "product-catalog"
  family             = local.catalog_name
  execution_role_arn = local.catalog_role
  image              = "${module.container_registry.repository_urls[local.catalog_repo]}@${data.aws_ecr_image.catalog[0].image_digest}"
  desired_count      = local.catalog_online ? 1 : 0
  log_group_name     = aws_cloudwatch_log_group.catalog[0].name
  region             = var.aws_region
  subnet_id          = local.catalog_subnet
  security_group_id  = local.catalog_sgs.catalog
  ports              = { https = 8081, grpc = 9091 }
  tags               = local.catalog_tags

  load_balancer = local.inventory_enabled ? {
    target_group_arn = aws_lb_target_group.catalog_grpc[0].arn
    port_name        = "grpc"
  } : null

  additional_load_balancers = var.web_enabled ? [{
    target_group_arn = aws_lb_target_group.web_api["catalog"].arn
    port_name        = "https"
  }] : []

  environment = {
    SPRING_PROFILES_ACTIVE = "qa"
    CATALOG_DB_HOST        = aws_db_instance.catalog[0].address
    JAVA_TOOL_OPTIONS      = "-XX:MaxRAMPercentage=55"
  }

  secret_refs = {
    CATALOG_DB_PASSWORD        = "${aws_secretsmanager_secret.catalog["app"].arn}:password::"
    CATALOG_MIGRATION_PASSWORD = "${aws_secretsmanager_secret.catalog["flyway"].arn}:password::"
    CATALOG_QA_JWT_KEY         = aws_secretsmanager_secret.catalog["jwt"].arn
    CATALOG_TLS_CERTIFICATE    = "${aws_secretsmanager_secret.catalog["tls"].arn}:certificate::"
    CATALOG_TLS_KEY            = "${aws_secretsmanager_secret.catalog["tls"].arn}:privateKey::"
    CATALOG_TLS_CA             = "${aws_secretsmanager_secret.catalog["tls"].arn}:ca::"
    CATALOG_RDS_CA             = "${aws_secretsmanager_secret.catalog["tls"].arn}:rdsCa::"
  }

  health_check = [
    "CMD", "curl", "--fail", "--silent", "--show-error", "--max-time", "4",
    "--cacert", "/app/runtime/catalog.pem", "--resolve", "catalog.qa.stockflow.internal:8081:127.0.0.1",
    "https://catalog.qa.stockflow.internal:8081/actuator/health/readiness"
  ]

  depends_on = [
    aws_lb_listener.catalog_grpc,
    aws_lb_listener_rule.web_api,
    terraform_data.catalog_init,
    aws_vpc_endpoint.workload,
    aws_vpc_security_group_egress_rule.catalog_https,
    aws_vpc_security_group_egress_rule.catalog_layers,
    aws_vpc_security_group_ingress_rule.workload_https
  ]
}

output "catalog_database" {
  description = "Private PostgreSQL instance identifier."
  value       = one(aws_db_instance.catalog[*].identifier)
}

output "catalog_service" {
  description = "QA service name."
  value       = one(module.catalog[*].service_name)
}
