resource "aws_db_parameter_group" "extended" {
  for_each = local.extended_services
  name     = each.value.family
  family   = "postgres17"
  tags     = each.value.tags

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "extended" {
  for_each = local.extended_services

  identifier                  = each.value.family
  engine                      = "postgres"
  engine_version              = "17"
  instance_class              = "db.t4g.micro"
  db_name                     = "stockflow_${each.key}"
  username                    = "stockflow_${each.key}_admin"
  manage_master_user_password = true

  storage_type           = "gp2"
  monitoring_interval    = 0
  allocated_storage      = 20
  storage_encrypted      = true
  multi_az               = false
  availability_zone      = module.networking.availability_zone
  publicly_accessible    = false
  vpc_security_group_ids = [aws_security_group.extended_db[each.key].id]
  # Reuse only the existing isolated database subnets.
  db_subnet_group_name = aws_db_subnet_group.catalog[0].name
  parameter_group_name = aws_db_parameter_group.extended[each.key].name

  backup_retention_period    = 1
  auto_minor_version_upgrade = true
  deletion_protection        = true
  skip_final_snapshot        = false
  final_snapshot_identifier  = "${each.value.family}-final"
  copy_tags_to_snapshot      = true
  tags                       = each.value.tags

  lifecycle {
    prevent_destroy = true
  }
}

# Only secret metadata belongs in state. The private initializer supplies values.
resource "aws_secretsmanager_secret" "extended" {
  for_each = {
    for pair in setproduct(keys(local.extended_services), ["app", "flyway", "tls"]) :
    "${pair[0]}/${pair[1]}" => local.extended_services[pair[0]].tags
  }

  name                    = "stockflow/qa/${each.key}"
  recovery_window_in_days = 7
  tags                    = each.value

  lifecycle {
    prevent_destroy = true
  }
}

resource "terraform_data" "extended_init" {
  for_each = local.extended_services
  input    = filesha256("${path.root}/../../../scripts/terraform/extended_private.py")

  triggers_replace = [
    aws_db_instance.extended[each.key].resource_id,
    [for suffix in ["app", "flyway", "tls"] : aws_secretsmanager_secret.extended["${each.key}/${suffix}"].arn]
  ]

  provisioner "local-exec" {
    interpreter = [pathexpand("~/StockFlow-infrastructure-evidence/STF-32/catalog-tools/Scripts/python.exe"), "-I", "-B"]
    command     = abspath("${path.root}/../../../scripts/terraform/extended_private.py")
    quiet       = true
    environment = {
      QA_SERVICE         = each.key
      QA_SCRIPT_SHA256   = self.input
      QA_DB_ID           = aws_db_instance.extended[each.key].resource_id
      QA_SUBNET          = local.catalog_subnet
      QA_VPC             = module.networking.vpc_id
      QA_DB_SG           = aws_security_group.extended_db[each.key].id
      QA_TASK_SG         = aws_security_group.extended_task[each.key].id
      QA_APPROVED_DIGEST = data.aws_ecr_image.extended[each.key].image_digest
      QA_SECRET_REFS     = jsonencode(local.extended_secret_refs[each.key])
    }
  }

  depends_on = [
    aws_vpc_endpoint.workload,
    aws_vpc_security_group_egress_rule.extended,
    aws_vpc_security_group_ingress_rule.extended,
    aws_vpc_security_group_egress_rule.extended_https,
    aws_vpc_security_group_egress_rule.extended_layers,
    aws_vpc_security_group_ingress_rule.workload_https,
    aws_cloudwatch_log_group.extended
  ]
}
