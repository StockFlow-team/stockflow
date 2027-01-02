locals {
  deployed   = { for key, service in var.services : key => service if contains(keys(var.images), service.name) }
  image_refs = { for key, service in local.deployed : key => "${aws_ecr_repository.service[key].repository_url}@${var.images[service.name]}" }

  # The qa profile is the only one with TLS, verified database connections and separate roles.
  environments = { for key, service in var.services : key => merge(
    {
      SPRING_PROFILES_ACTIVE  = "qa"
      SERVER_PORT             = tostring(service.port)
      JAVA_TOOL_OPTIONS       = "-XX:MaxRAMPercentage=55"
      "${upper(key)}_DB_HOST" = aws_db_instance.service[key].address
    },
    contains(service.uses, "catalog") ? {
      CATALOG_GRPC_HOST         = "catalog.${local.domain}"
      PRODUCT_CATALOG_GRPC_PORT = "9091"
    } : {},
    length(setintersection(service.uses, ["kafka", "rabbitmq"])) > 0 ? { "${upper(key)}_EVENTS_ENABLED" = "true" } : {},
    contains(service.uses, "kafka") ? { KAFKA_BOOTSTRAP_SERVERS = "kafka.${local.domain}:${local.broker_ports.kafka}" } : {},
    contains(service.uses, "rabbitmq") ? {
      RABBITMQ_HOST = "rabbitmq.${local.domain}"
      RABBITMQ_PORT = tostring(local.broker_ports.rabbitmq)
      RABBITMQ_USER = "stockflow"
    } : {},
    # The bundle makes STARTTLS trust the private authority of Mailpit. The host name is still verified.
    contains(service.uses, "mail") ? {
      "${upper(key)}_SMTP_HOST"    = "mail.${local.domain}"
      "${upper(key)}_SMTP_PORT"    = tostring(local.broker_ports.mail)
      "${upper(key)}_EMAIL_SENDER" = "notifications@${local.domain}"
      SPRING_MAIL_SSL_ENABLED      = "false"
      SPRING_MAIL_SSL_BUNDLE       = "smtp"
    } : {},
    service.environment
  ) }

  # References only. ECS reads the values when a task starts.
  secret_refs = { for key, service in var.services : key => merge(
    {
      "${upper(key)}_DB_PASSWORD"        = "${aws_secretsmanager_secret.this["${key}/app"].arn}:password::"
      "${upper(key)}_MIGRATION_PASSWORD" = "${aws_secretsmanager_secret.this["${key}/flyway"].arn}:password::"
      "${upper(key)}_TLS_CERTIFICATE"    = "${aws_secretsmanager_secret.this["${key}/tls"].arn}:certificate::"
      "${upper(key)}_TLS_KEY"            = "${aws_secretsmanager_secret.this["${key}/tls"].arn}:privateKey::"
      "${upper(key)}_TLS_CA"             = "${aws_secretsmanager_secret.this["${key}/tls"].arn}:ca::"
      "${upper(key)}_RDS_CA"             = "${aws_secretsmanager_secret.this["${key}/tls"].arn}:rdsCa::"
      "${upper(key)}_QA_JWT_KEY"         = aws_secretsmanager_secret.this["shared/jwt"].arn
    },
    contains(service.uses, "catalog") ? { CATALOG_TLS_CA = "${aws_secretsmanager_secret.this["catalog/tls"].arn}:ca::" } : {},
    contains(service.uses, "rabbitmq") ? { RABBITMQ_PASSWORD = "${aws_secretsmanager_secret.this["brokers/rabbitmq"].arn}:password::" } : {},
    contains(service.uses, "mail") ? {
      SPRING_SSL_BUNDLE_PEM_SMTP_TRUSTSTORE_CERTIFICATE = "${aws_secretsmanager_secret.this["brokers/mail"].arn}:ca::"
    } : {}
  ) }
}

resource "aws_ecs_cluster" "this" {
  name = "${local.prefix}-cluster"
  tags = local.tags

  setting {
    name  = "containerInsights"
    value = "disabled"
  }

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_ecs_cluster_capacity_providers" "this" {
  cluster_name       = aws_ecs_cluster.this.name
  capacity_providers = ["FARGATE"]

  default_capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
  }
}

resource "aws_cloudwatch_log_group" "service" {
  for_each = var.services

  name              = "/stockflow/${local.environment}/${each.value.name}"
  retention_in_days = var.settings.log_retention_days
  tags              = local.service_tags[each.key]
}

resource "aws_ecs_task_definition" "service" {
  for_each = local.deployed

  family                   = "${local.prefix}-${each.value.name}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.settings.task.cpu
  memory                   = var.settings.task.memory
  execution_role_arn       = local.lab_role
  tags                     = local.service_tags[each.key]

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }

  volume {
    name = "runtime"
  }

  # The role is only for the Fargate agent. The application itself has no AWS permissions.
  # The values that ECS fills by default are explicit, so an unchanged service stays unchanged.
  container_definitions = jsonencode([{
    name                   = each.value.name
    image                  = local.image_refs[each.key]
    user                   = "10001:10001"
    essential              = true
    readonlyRootFilesystem = true
    linuxParameters        = { capabilities = { add = [], drop = ["ALL"] } }
    stopTimeout            = 60
    mountPoints            = [{ sourceVolume = "runtime", containerPath = "/app/runtime", readOnly = false }]
    portMappings = [for name, port in merge({ https = each.value.port }, each.key == "catalog" ? { grpc = 9091 } : {}) :
      { name = name, containerPort = port, hostPort = port, protocol = "tcp" }
    ]
    systemControls = []
    volumesFrom    = []
    environment    = [for name, value in local.environments[each.key] : { name = name, value = value }]
    secrets        = [for name, arn in local.secret_refs[each.key] : { name = name, valueFrom = arn }]
    healthCheck = {
      command = [
        "CMD", "curl", "--fail", "--silent", "--show-error", "--max-time", "4",
        "--cacert", "/app/runtime/${each.key}.pem",
        "--resolve", "${each.key}.${local.domain}:${each.value.port}:127.0.0.1",
        "https://${each.key}.${local.domain}:${each.value.port}/actuator/health/readiness"
      ]
      interval    = 15
      timeout     = 5
      retries     = 3
      startPeriod = 90
    }
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-region        = local.region
        awslogs-group         = aws_cloudwatch_log_group.service[each.key].name
        awslogs-stream-prefix = "ecs"
      }
    }
  }])

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_ecs_service" "service" {
  for_each = local.deployed

  name                   = each.value.name
  cluster                = aws_ecs_cluster.this.arn
  task_definition        = aws_ecs_task_definition.service[each.key].arn
  launch_type            = "FARGATE"
  platform_version       = "1.4.0"
  desired_count          = 1
  enable_execute_command = false
  wait_for_steady_state  = true
  propagate_tags         = "SERVICE"
  tags                   = local.service_tags[each.key]

  # The old task stops first. Two copies of every service could exceed the vCPU quota of the lab.
  deployment_minimum_healthy_percent = 0
  deployment_maximum_percent         = 100
  health_check_grace_period_seconds  = 120

  load_balancer {
    target_group_arn = aws_lb_target_group.service[each.key].arn
    container_name   = each.value.name
    container_port   = each.value.port
  }

  dynamic "load_balancer" {
    for_each = each.key == "catalog" ? [aws_lb_target_group.grpc.arn] : []
    content {
      target_group_arn = load_balancer.value
      container_name   = each.value.name
      container_port   = 9091
    }
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = [aws_subnet.private["application-${local.zone}"].id]
    security_groups  = [aws_security_group.service[each.key].id]
    assign_public_ip = false
  }

  timeouts {
    create = "15m"
    update = "15m"
  }

  # The pause script sets the count to zero. A plan must not start the services again.
  lifecycle {
    ignore_changes = [desired_count]
  }

  # Every target group needs its load balancer first, and every service its initialized database.
  depends_on = [
    terraform_data.database,
    aws_lb_listener_rule.service,
    aws_lb_listener.grpc,
    aws_route53_record.server,
    aws_route53_record.catalog,
  ]
}

# Inventory and Expiration call Catalog through a private TCP listener that does not end TLS.
resource "aws_lb" "grpc" {
  name               = "${local.short}-catalog-grpc"
  internal           = true
  load_balancer_type = "network"
  subnets            = [aws_subnet.private["application-${local.zone}"].id]
  security_groups    = [aws_security_group.grpc.id]
  tags               = local.tags
}

resource "aws_lb_target_group" "grpc" {
  name        = "${local.short}-catalog-grpc"
  target_type = "ip"
  port        = 9091
  protocol    = "TCP"
  vpc_id      = module.networking.vpc_id
  tags        = local.tags

  health_check {
    protocol          = "TCP"
    port              = "traffic-port"
    interval          = 10
    healthy_threshold = 2
  }
}

resource "aws_lb_listener" "grpc" {
  load_balancer_arn = aws_lb.grpc.arn
  port              = 9091
  protocol          = "TCP"
  tags              = local.tags

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.grpc.arn
  }
}

resource "aws_route53_record" "catalog" {
  zone_id = aws_route53_zone.internal.zone_id
  name    = "catalog.${local.domain}"
  type    = "A"

  alias {
    name                   = aws_lb.grpc.dns_name
    zone_id                = aws_lb.grpc.zone_id
    evaluate_target_health = true
  }
}
