# An absent release leaves the two existing deployments alone.
variable "extended" {
  description = "Reviewed QA release from a single develop push. Use the executable digests and confirm LabRole for ECS execution only."
  type = object({
    source_commit          = string
    run_id                 = string
    attempt                = number
    academy_allows_labrole = bool
    approved_digests = object({
      identity   = string
      expiration = string
    })
  })
  default = null

  validation {
    condition = var.extended == null ? true : try(
      var.extended_registry_enabled && var.extended.academy_allows_labrole &&
      can(regex("^[a-f0-9]{40}$", var.extended.source_commit)) &&
      can(regex("^[1-9][0-9]*$", var.extended.run_id)) &&
      var.extended.attempt >= 1 && floor(var.extended.attempt) == var.extended.attempt &&
      var.extended.approved_digests.identity != var.extended.approved_digests.expiration &&
      alltrue([for digest in var.extended.approved_digests : can(regex("^sha256:[0-9a-f]{64}$", digest))]),
    false)
    error_message = "Provide the QA registries, approved execution role, full commit, run, attempt and two distinct approved digests."
  }
}

locals {
  extended_definitions = {
    for name, port in { identity = 8083, expiration = 8084 } : name => {
      port                       = port
      service                    = "${name}-management"
      family                     = "stockflow-qa-${name}-management"
      repository                 = "stockflow/${name}-management"
      host                       = "${name}.qa.stockflow.internal"
      tags                       = merge(local.common_tags, { Service = "${name}-management", Ticket = "STF-41" })
    }
  }
  extended_services = var.extended == null ? {} : local.extended_definitions
  extended_tag      = var.extended == null ? null : "sha-${var.extended.source_commit}-run-${var.extended.run_id}-a${var.extended.attempt}"

  extended_secret_refs = {
    for name, service in local.extended_services : name => merge({
      "${upper(name)}_DB_PASSWORD"        = "${aws_secretsmanager_secret.extended["${name}/app"].arn}:password::"
      "${upper(name)}_MIGRATION_PASSWORD" = "${aws_secretsmanager_secret.extended["${name}/flyway"].arn}:password::"
      "${upper(name)}_TLS_CERTIFICATE"    = "${aws_secretsmanager_secret.extended["${name}/tls"].arn}:certificate::"
      "${upper(name)}_TLS_KEY"            = "${aws_secretsmanager_secret.extended["${name}/tls"].arn}:privateKey::"
      "${upper(name)}_TLS_CA"             = "${aws_secretsmanager_secret.extended["${name}/tls"].arn}:ca::"
      "${upper(name)}_RDS_CA"             = "${aws_secretsmanager_secret.extended["${name}/tls"].arn}:rdsCa::"
      "${upper(name)}_QA_JWT_KEY"         = aws_secretsmanager_secret.catalog["jwt"].arn
      }, name == "expiration" ? {
      CATALOG_TLS_CA = "${aws_secretsmanager_secret.catalog["tls"].arn}:ca::"
    } : {})
  }
}

# The publisher pushes a single linux/amd64 manifest for each immutable tag.
data "aws_ecr_image" "extended" {
  for_each        = local.extended_services
  registry_id     = local.aws_account_ids.qa
  repository_name = module.container_registry.repository_names[each.value.repository]
  image_tag       = local.extended_tag

  lifecycle {
    postcondition {
      condition     = self.image_digest == var.extended.approved_digests[each.key]
      error_message = "The approved executable digest does not match the immutable CI release tag."
    }
  }
}

resource "aws_cloudwatch_log_group" "extended" {
  for_each          = local.extended_services
  name              = "/stockflow/qa/${each.value.service}"
  retention_in_days = 1
  tags              = each.value.tags
}

module "extended" {
  for_each = local.extended_services
  source   = "../../modules/compute/ecs-workload"

  cluster_arn        = module.ecs_foundation.cluster_arn
  name               = each.value.service
  family             = each.value.family
  execution_role_arn = local.catalog_role
  image              = "${module.container_registry.repository_urls[each.value.repository]}@${data.aws_ecr_image.extended[each.key].image_digest}"
  desired_count      = 1
  log_group_name     = aws_cloudwatch_log_group.extended[each.key].name
  region             = var.aws_region
  subnet_id          = local.catalog_subnet
  security_group_id  = aws_security_group.extended_task[each.key].id
  ports              = { https = each.value.port }
  tags               = each.value.tags
  secret_refs        = local.extended_secret_refs[each.key]

  load_balancer = {
    target_group_arn = aws_lb_target_group.web_api[each.key].arn
    port_name        = "https"
  }

  environment = merge({
    SPRING_PROFILES_ACTIVE         = "qa"
    "${upper(each.key)}_DB_HOST"   = aws_db_instance.extended[each.key].address
    "${upper(each.key)}_HTTP_PORT" = tostring(each.value.port)
    JAVA_TOOL_OPTIONS              = "-XX:MaxRAMPercentage=55"
    }, each.key == "expiration" ? {
    CATALOG_GRPC_HOST         = local.catalog_grpc_host
    PRODUCT_CATALOG_GRPC_PORT = "9091"
  } : {})

  health_check = [
    "CMD", "curl", "--fail", "--silent", "--show-error", "--max-time", "4",
    "--cacert", "/app/runtime/${each.key}.pem", "--resolve", "${each.value.host}:${each.value.port}:127.0.0.1",
    "https://${each.value.host}:${each.value.port}/actuator/health/readiness"
  ]

  depends_on = [
    terraform_data.extended_init,
    aws_lb_listener_rule.web_api,
    aws_lb_listener_rule.expiration_batches,
    aws_route53_record.catalog_grpc,
    module.catalog
  ]
}
