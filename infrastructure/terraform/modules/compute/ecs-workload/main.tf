terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

resource "aws_ecs_task_definition" "this" {
  family                   = var.family
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = "512"
  memory                   = "1024"
  execution_role_arn       = var.execution_role_arn
  tags                     = var.tags

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }

  volume {
    name = "runtime"
  }

  # Keep the signed-off image entrypoint. The application receives no task role.
  container_definitions = jsonencode([{
    name                   = var.name
    image                  = var.image
    user                   = "10001:10001"
    essential              = true
    readonlyRootFilesystem = true
    # Keep the defaults returned by ECS explicit so a service-only update does
    # not register a new task revision. awsvpc uses identical host and container ports.
    linuxParameters = { capabilities = { add = [], drop = ["ALL"] } }
    stopTimeout     = 60
    mountPoints     = [{ sourceVolume = "runtime", containerPath = "/app/runtime", readOnly = false }]
    portMappings    = [for name, port in var.ports : { name = name, containerPort = port, hostPort = port, protocol = "tcp" }]
    systemControls  = []
    volumesFrom     = []
    environment     = [for name, value in var.environment : { name = name, value = value }]
    secrets         = [for name, arn in var.secret_refs : { name = name, valueFrom = arn }]
    healthCheck = {
      command     = var.health_check
      interval    = 15
      timeout     = 5
      retries     = 3
      startPeriod = 90
    }
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-region        = var.region
        awslogs-group         = var.log_group_name
        awslogs-stream-prefix = "ecs"
      }
    }
  }])

  lifecycle {
    create_before_destroy = true
  }
}

locals {
  load_balancers = concat(var.load_balancer[*], var.additional_load_balancers)
}

resource "aws_ecs_service" "this" {
  name                   = var.name
  cluster                = var.cluster_arn
  task_definition        = aws_ecs_task_definition.this.arn
  launch_type            = "FARGATE"
  platform_version       = "1.4.0"
  desired_count          = var.desired_count
  enable_execute_command = false
  wait_for_steady_state  = true
  propagate_tags         = "SERVICE"
  tags                   = var.tags

  deployment_minimum_healthy_percent = 0
  deployment_maximum_percent         = 100

  health_check_grace_period_seconds = length(local.load_balancers) == 0 ? null : 90

  dynamic "load_balancer" {
    for_each = local.load_balancers
    content {
      target_group_arn = load_balancer.value.target_group_arn
      container_name   = var.name
      container_port   = var.ports[load_balancer.value.port_name]
    }
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = [var.subnet_id]
    security_groups  = [var.security_group_id]
    assign_public_ip = false
  }

  timeouts {
    create = "12m"
    update = "12m"
  }
}
