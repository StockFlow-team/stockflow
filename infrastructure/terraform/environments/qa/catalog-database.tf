resource "aws_db_subnet_group" "catalog" {
  count      = local.catalog_enabled ? 1 : 0
  name       = local.catalog_name
  subnet_ids = values(module.ecs_foundation.database_subnet_ids)
  tags       = local.catalog_tags
}

resource "aws_db_parameter_group" "catalog" {
  count  = local.catalog_enabled ? 1 : 0
  name   = local.catalog_name
  family = "postgres17"
  tags   = local.catalog_tags

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "catalog" {
  count = local.catalog_enabled ? 1 : 0

  identifier                  = local.catalog_name
  engine                      = "postgres"
  engine_version              = "17"
  instance_class              = "db.t4g.micro"
  db_name                     = "stockflow_catalog"
  username                    = "stockflow_catalog_admin"
  manage_master_user_password = true

  storage_type           = "gp2"
  monitoring_interval    = 0
  allocated_storage      = 20
  storage_encrypted      = true
  multi_az               = false
  availability_zone      = module.networking.availability_zone
  publicly_accessible    = false
  vpc_security_group_ids = [local.catalog_sgs.catalog-db]
  db_subnet_group_name   = aws_db_subnet_group.catalog[0].name
  parameter_group_name   = aws_db_parameter_group.catalog[0].name

  backup_retention_period    = 1
  auto_minor_version_upgrade = true
  deletion_protection        = true
  skip_final_snapshot        = false
  final_snapshot_identifier  = "${local.catalog_name}-final"
  copy_tags_to_snapshot      = true
  tags                       = local.catalog_tags

  lifecycle {
    prevent_destroy = true
  }
}

# Terraform owns secret metadata only. No password, private key, or secret version
# is supplied to the provider or emitted in the plan.
resource "aws_secretsmanager_secret" "catalog" {
  for_each = local.catalog_enabled ? toset(["app", "flyway", "jwt", "tls"]) : toset([])

  name                    = "stockflow/qa/catalog/${each.key}"
  recovery_window_in_days = 7
  tags                    = local.catalog_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "terraform_data" "catalog_init" {
  count = local.catalog_deploy ? 1 : 0

  input = filesha256("${path.root}/../../../scripts/terraform/catalog_private.py")

  triggers_replace = [
    aws_db_instance.catalog[0].resource_id,
    [for secret in aws_secretsmanager_secret.catalog : secret.arn]
  ]

  provisioner "local-exec" {
    interpreter = [pathexpand("~/StockFlow-infrastructure-evidence/STF-32/catalog-tools/Scripts/python.exe"), "-I", "-B"]
    command     = abspath("${path.root}/../../../scripts/terraform/catalog_private.py")
    quiet       = true
    environment = {
      CATALOG_PHASE           = "bootstrap"
      CATALOG_DB_ID           = aws_db_instance.catalog[0].resource_id
      CATALOG_SUBNET          = local.catalog_subnet
      CATALOG_APPROVED_DIGEST = data.aws_ecr_image.catalog[0].image_digest
      CATALOG_SCRIPT_SHA256   = self.input
      CATALOG_DB_SG           = local.catalog_sgs.catalog-db
      CATALOG_TASK_SG         = local.catalog_sgs.catalog
    }
  }

  depends_on = [
    aws_vpc_endpoint.workload,
    aws_vpc_security_group_egress_rule.catalog_https,
    aws_vpc_security_group_egress_rule.catalog_layers,
    aws_cloudwatch_log_group.catalog
  ]
}
