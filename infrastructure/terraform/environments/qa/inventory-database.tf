resource "aws_db_parameter_group" "inventory" {
  count  = local.inventory_enabled ? 1 : 0
  name   = local.inventory_name
  family = "postgres17"
  tags   = local.inventory_tags

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "inventory" {
  count = local.inventory_enabled ? 1 : 0

  identifier                  = local.inventory_name
  engine                      = "postgres"
  engine_version              = "17"
  instance_class              = "db.t4g.micro"
  db_name                     = "stockflow_inventory"
  username                    = "stockflow_inventory_admin"
  manage_master_user_password = true

  storage_type           = "gp2"
  monitoring_interval    = 0
  allocated_storage      = 20
  storage_encrypted      = true
  multi_az               = false
  availability_zone      = module.networking.availability_zone
  publicly_accessible    = false
  vpc_security_group_ids = [local.inventory_sgs.inventory-db]
  # Reuse only the existing isolated database subnets.
  db_subnet_group_name = aws_db_subnet_group.catalog[0].name
  parameter_group_name = aws_db_parameter_group.inventory[0].name

  backup_retention_period    = 1
  auto_minor_version_upgrade = true
  deletion_protection        = true
  skip_final_snapshot        = false
  final_snapshot_identifier  = "${local.inventory_name}-final"
  copy_tags_to_snapshot      = true
  tags                       = local.inventory_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_secretsmanager_secret" "inventory" {
  for_each = local.inventory_enabled ? toset(["app", "flyway", "tls"]) : toset([])

  name                    = "stockflow/qa/inventory/${each.key}"
  recovery_window_in_days = 7
  tags                    = local.inventory_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "terraform_data" "inventory_init" {
  count = local.inventory_enabled ? 1 : 0
  input = filesha256("${path.root}/../../../scripts/terraform/inventory_private.py")

  triggers_replace = [
    aws_db_instance.inventory[0].resource_id,
    [for secret in aws_secretsmanager_secret.inventory : secret.arn]
  ]

  provisioner "local-exec" {
    interpreter = [pathexpand("~/StockFlow-infrastructure-evidence/STF-32/catalog-tools/Scripts/python.exe"), "-I", "-B"]
    command     = abspath("${path.root}/../../../scripts/terraform/inventory_private.py")
    quiet       = true
    environment = {
      INVENTORY_DB_ID           = aws_db_instance.inventory[0].resource_id
      INVENTORY_SUBNET          = local.inventory_subnet
      INVENTORY_APPROVED_DIGEST = local.inventory_digest
      INVENTORY_SCRIPT_SHA256   = self.input
      INVENTORY_DB_SG           = local.inventory_sgs.inventory-db
      INVENTORY_TASK_SG         = local.inventory_sgs.inventory
      INVENTORY_SECRET_REFS     = jsonencode(local.inventory_secret_refs)
    }
  }

  depends_on = [
    aws_vpc_endpoint.workload,
    aws_vpc_security_group_egress_rule.inventory_https,
    aws_vpc_security_group_egress_rule.inventory_layers,
    aws_vpc_security_group_ingress_rule.workload_https,
    aws_cloudwatch_log_group.inventory
  ]
}
