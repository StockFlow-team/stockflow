mock_provider "aws" {}

variables {
  name               = "catalog"
  family             = "test-catalog"
  cluster_arn        = "arn:aws:ecs:us-east-1:123456789012:cluster/test"
  execution_role_arn = "arn:aws:iam::123456789012:role/TestExecution"
  region             = "us-east-1"
  image              = "123456789012.dkr.ecr.us-east-1.amazonaws.com/catalog@sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
  log_group_name     = "/test/catalog"
  subnet_id          = "subnet-12345678"
  security_group_id  = "sg-12345678"
  ports              = { https = 8081, grpc = 9091 }
  tags               = {}
  desired_count      = 1
  environment        = { SPRING_PROFILES_ACTIVE = "qa" }
  health_check       = ["CMD", "curl", "--fail", "https://example.invalid/health"]
  secret_refs        = { CERT = "arn:aws:secretsmanager:us-east-1:123456789012:secret:test/cert-123456:certificate::" }
}

run "private_fargate" {
  command = plan

  assert {
    condition = (
      aws_ecs_service.this.desired_count == 1 &&
      aws_ecs_service.this.launch_type == "FARGATE" &&
      !aws_ecs_service.this.enable_execute_command &&
      !aws_ecs_service.this.network_configuration[0].assign_public_ip &&
      aws_ecs_task_definition.this.execution_role_arn == var.execution_role_arn &&
      aws_ecs_task_definition.this.task_role_arn == null &&
      aws_ecs_task_definition.this.cpu == "512" && aws_ecs_task_definition.this.memory == "1024"
    )
    error_message = "Expected a single private task without application credentials."
  }

  assert {
    condition = (
      one(jsondecode(aws_ecs_task_definition.this.container_definitions)).image == var.image &&
      one(jsondecode(aws_ecs_task_definition.this.container_definitions)).readonlyRootFilesystem &&
      one(jsondecode(aws_ecs_task_definition.this.container_definitions)).secrets[0].valueFrom == var.secret_refs.CERT
    )
    error_message = "Expected a pinned image, read-only root and a Secrets Manager reference."
  }
}

run "reject_mutable_image" {
  command = plan
  variables {
    image = "123456789012.dkr.ecr.us-east-1.amazonaws.com/catalog:latest"
  }
  expect_failures = [var.image]
}

run "reject_inline_secret" {
  command = plan
  variables {
    secret_refs = { CERT = "not-an-arn" }
  }
  expect_failures = [var.secret_refs]
}

run "suspend" {
  command = plan
  variables {
    desired_count = 0
  }
  assert {
    condition     = aws_ecs_service.this.desired_count == 0
    error_message = "Suspension must leave no desired tasks."
  }
}
