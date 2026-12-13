# Keep the existing catalog input when enabling inventory in the shared QA state.
variable "inventory" {
  description = "Set to an object to enable the approved Inventory release and private Catalog routing."
  type = object({
    online = optional(bool, true)
  })
  default = null

  validation {
    condition = var.inventory == null ? true : (
      try(var.catalog.approved_image_digest, null) == "sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a" &&
      try(var.catalog.academy_allows_labrole, false) &&
      var.aws_region == "us-east-1" && local.environment == "qa" && terraform.workspace == "default"
    )
    error_message = "Inventory requires the deployed QA Catalog release, execution role and default workspace."
  }
}

locals {
  inventory_enabled = var.inventory != null
  inventory_online  = try(var.inventory.online, false)
  inventory_name    = "stockflow-qa-inventory-management"
  inventory_tags    = merge(local.common_tags, { Service = "inventory-management", Ticket = "STF-32" })
  inventory_repo    = "stockflow/inventory-management"
  # linux/amd64 manifest from run 49048391969, not its multi-platform index.
  inventory_digest  = "sha256:b4732cc09c46a50b98bb3f9f86615bbd531c9bdbf1a62d8a2a9ce70ca1a1aae5"
  inventory_subnet  = module.ecs_foundation.application_subnet_ids[local.catalog_zone]
  inventory_sgs     = module.ecs_foundation.security_group_ids
  inventory_host    = "inventory.qa.stockflow.internal"
  catalog_grpc_host = "catalog.qa.stockflow.internal"

  # ECS resolves each JSON key. Neither the Catalog key pair nor its DB credentials
  # are supplied to Inventory. The common QA JWT realm uses the existing signing key.
  inventory_secret_refs = local.inventory_enabled ? {
    INVENTORY_DB_PASSWORD        = "${aws_secretsmanager_secret.inventory["app"].arn}:password::"
    INVENTORY_MIGRATION_PASSWORD = "${aws_secretsmanager_secret.inventory["flyway"].arn}:password::"
    INVENTORY_TLS_CERTIFICATE    = "${aws_secretsmanager_secret.inventory["tls"].arn}:certificate::"
    INVENTORY_TLS_KEY            = "${aws_secretsmanager_secret.inventory["tls"].arn}:privateKey::"
    INVENTORY_TLS_CA             = "${aws_secretsmanager_secret.inventory["tls"].arn}:ca::"
    INVENTORY_RDS_CA             = "${aws_secretsmanager_secret.inventory["tls"].arn}:rdsCa::"
    INVENTORY_QA_JWT_KEY         = aws_secretsmanager_secret.catalog["jwt"].arn
    CATALOG_TLS_CA               = "${aws_secretsmanager_secret.catalog["tls"].arn}:ca::"
  } : {}
}

resource "aws_cloudwatch_log_group" "inventory" {
  count             = local.inventory_enabled ? 1 : 0
  name              = "/stockflow/qa/inventory-management"
  retention_in_days = 1
  tags              = local.inventory_tags
}

module "inventory" {
  count  = local.inventory_enabled ? 1 : 0
  source = "../../modules/compute/ecs-workload"

  cluster_arn        = module.ecs_foundation.cluster_arn
  name               = "inventory-management"
  family             = local.inventory_name
  execution_role_arn = local.catalog_role
  image              = "${module.container_registry.repository_urls[local.inventory_repo]}@${local.inventory_digest}"
  desired_count      = local.inventory_online ? 1 : 0
  log_group_name     = aws_cloudwatch_log_group.inventory[0].name
  region             = var.aws_region
  subnet_id          = local.inventory_subnet
  security_group_id  = local.inventory_sgs.inventory
  ports              = { https = 8082 }
  tags               = local.inventory_tags
  secret_refs        = local.inventory_secret_refs

  load_balancer = var.web_enabled ? {
    target_group_arn = aws_lb_target_group.web_api["inventory"].arn
    port_name        = "https"
  } : null

  environment = {
    SPRING_PROFILES_ACTIVE    = "qa"
    INVENTORY_DB_HOST         = aws_db_instance.inventory[0].address
    INVENTORY_HTTP_PORT       = "8082"
    CATALOG_GRPC_HOST         = local.catalog_grpc_host
    PRODUCT_CATALOG_GRPC_PORT = "9091"
    JAVA_TOOL_OPTIONS         = "-XX:MaxRAMPercentage=55"
  }

  health_check = [
    "CMD", "curl", "--fail", "--silent", "--show-error", "--max-time", "4",
    "--cacert", "/app/runtime/inventory.pem", "--resolve", "${local.inventory_host}:8082:127.0.0.1",
    "https://${local.inventory_host}:8082/actuator/health/readiness"
  ]

  depends_on = [
    aws_lb_listener_rule.web_api,
    terraform_data.inventory_init,
    aws_route53_record.catalog_grpc,
    module.catalog
  ]
}

output "inventory_database" {
  description = "Private inventory PostgreSQL identifier."
  value       = one(aws_db_instance.inventory[*].identifier)
}

output "inventory_service" {
  description = "Private Inventory Management service."
  value       = one(module.inventory[*].service_name)
}
