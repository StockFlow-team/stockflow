resource "aws_db_subnet_group" "private" {
  name       = local.prefix
  subnet_ids = [for zone in var.settings.zone_ids : aws_subnet.private["database-${zone}"].id]
  tags       = local.tags
}

resource "aws_db_parameter_group" "postgres" {
  name   = "${local.prefix}-postgres17"
  family = "postgres17"
  tags   = local.tags

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "service" {
  for_each = var.services

  identifier                  = "${local.prefix}-${each.value.name}"
  engine                      = "postgres"
  engine_version              = "17"
  instance_class              = var.settings.database.instance_class
  db_name                     = "stockflow_${each.key}"
  username                    = "stockflow_${each.key}_admin"
  manage_master_user_password = true

  storage_type           = "gp2"
  allocated_storage      = var.settings.database.storage_gb
  storage_encrypted      = true
  monitoring_interval    = 0
  multi_az               = false
  availability_zone      = aws_subnet.private["database-${local.zone}"].availability_zone
  publicly_accessible    = false
  vpc_security_group_ids = [aws_security_group.database[each.key].id]
  db_subnet_group_name   = aws_db_subnet_group.private.name
  parameter_group_name   = aws_db_parameter_group.postgres.name

  backup_retention_period    = var.settings.database.backup_days
  auto_minor_version_upgrade = true
  deletion_protection        = var.settings.database.deletion_protection
  skip_final_snapshot        = false
  final_snapshot_identifier  = "${local.prefix}-${each.value.name}-final"
  copy_tags_to_snapshot      = true
  tags                       = local.service_tags[each.key]

  lifecycle {
    prevent_destroy = true
  }
}

# One private task for each new database. It creates the two roles, runs the migrations of the
# image and grants the privileges. Only a different database repeats it, never a new image.
resource "terraform_data" "database" {
  for_each = local.deployed

  triggers_replace = aws_db_instance.service[each.key].resource_id

  provisioner "local-exec" {
    interpreter = concat(var.python, [local.deploy_script])
    command     = "database"
    quiet       = true
    environment = {
      PLATFORM_SPEC = jsonencode({
        account_id     = var.settings.account_id
        region         = local.region
        environment    = local.environment
        service        = each.key
        name           = each.value.name
        port           = each.value.port
        host           = "${each.key}.${local.domain}"
        tables         = each.value.tables
        image          = local.image_refs[each.key]
        cluster        = aws_ecs_cluster.this.name
        execution_role = local.lab_role
        subnet         = aws_subnet.private["application-${local.zone}"].id
        security_group = aws_security_group.service[each.key].id
        owner_secret   = aws_db_instance.service[each.key].master_user_secret[0].secret_arn
        app_secret     = aws_secretsmanager_secret.this["${each.key}/app"].arn
        flyway_secret  = aws_secretsmanager_secret.this["${each.key}/flyway"].arn
        variables      = local.environments[each.key]
        secrets        = local.secret_refs[each.key]
      })
    }
  }

  depends_on = [
    terraform_data.secrets,
    aws_vpc_endpoint.workload,
    aws_vpc_security_group_egress_rule.private,
    aws_vpc_security_group_ingress_rule.private,
    aws_vpc_security_group_egress_rule.layers,
    aws_route_table_association.private,
    aws_ecs_cluster_capacity_providers.this,
  ]
}
