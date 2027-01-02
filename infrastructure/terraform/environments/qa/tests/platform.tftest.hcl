# Offline checks of the platform module with the settings of QA. The provider is simulated, and the
# initialization script is replaced by a command that does nothing. The steps share one state.
mock_provider "aws" {
  mock_resource "aws_db_instance" {
    defaults = {
      master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:us-east-1:123456789012:secret:rds!db-example" }]
    }
  }
  mock_resource "aws_vpc_endpoint" {
    defaults = { network_interface_ids = ["eni-1", "eni-2"] }
  }
  mock_data "aws_network_interface" {
    defaults = { private_ip = "10.10.10.5" }
  }

  # The provider checks the shape of these references.
  mock_resource "aws_lb" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:123456789012:loadbalancer/app/example/1" }
  }
  mock_resource "aws_lb_listener" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:123456789012:listener/app/example/1/2" }
  }
  mock_resource "aws_lb_target_group" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:123456789012:targetgroup/example/1" }
  }
  mock_resource "aws_ecs_cluster" {
    defaults = { arn = "arn:aws:ecs:us-east-1:123456789012:cluster/example" }
  }
}

variables {
  settings = jsondecode(file("settings.json"))
  python   = ["python", "-c", "pass"]
  images   = {}
}

run "empty_account" {
  module {
    source = "../../modules/platform"
  }

  assert {
    condition     = length(aws_ecr_repository.service) == 8 && length(aws_db_instance.service) == 8 && length(aws_secretsmanager_secret.this) == 27
    error_message = "The first apply must create the repositories, the databases and the empty secrets."
  }

  assert {
    condition     = length(aws_ecs_service.service) == 0 && length(aws_ecs_task_definition.service) == 0 && length(terraform_data.database) == 0
    error_message = "Without images there must be no service and no database initialization."
  }

  assert {
    condition = alltrue([for database in aws_db_instance.service :
      database.storage_encrypted && database.deletion_protection && !database.publicly_accessible &&
      database.availability_zone == aws_subnet.private["database-use1-az5"].availability_zone
    ])
    error_message = "Every database must be private, encrypted, protected and in a zone of its subnet group."
  }

  assert {
    condition     = length(distinct([for database in aws_db_instance.service : database.identifier])) == 8
    error_message = "Every service needs its own database."
  }
}

run "all_services" {
  module {
    source = "../../modules/platform"
  }

  variables {
    images = {
      product-catalog          = "sha256:1111111111111111111111111111111111111111111111111111111111111111"
      inventory-management     = "sha256:2222222222222222222222222222222222222222222222222222222222222222"
      identity-management      = "sha256:3333333333333333333333333333333333333333333333333333333333333333"
      expiration-management    = "sha256:4444444444444444444444444444444444444444444444444444444444444444"
      monitoring-management    = "sha256:5555555555555555555555555555555555555555555555555555555555555555"
      alert-management         = "sha256:6666666666666666666666666666666666666666666666666666666666666666"
      notification-management  = "sha256:7777777777777777777777777777777777777777777777777777777777777777"
      replenishment-management = "sha256:8888888888888888888888888888888888888888888888888888888888888888"
    }
  }

  assert {
    condition     = length(aws_ecs_service.service) == 8 && length(terraform_data.database) == 8
    error_message = "Every digest must create its service and initialize its database."
  }

  assert {
    condition = alltrue([for service in aws_ecs_service.service :
      !service.network_configuration[0].assign_public_ip && !service.enable_execute_command
    ])
    error_message = "The tasks must have no public address and no remote console."
  }

  assert {
    condition = alltrue([for key, definition in aws_ecs_task_definition.service :
      endswith(jsondecode(definition.container_definitions)[0].image, "@${var.images[var.services[key].name]}") &&
      jsondecode(definition.container_definitions)[0].readonlyRootFilesystem &&
      definition.task_role_arn == null
    ])
    error_message = "Every task must use its digest, a read-only disk and no role for the application."
  }

  # Names of the variables that the task of each service receives.
  assert {
    condition = alltrue([for key, service in var.services :
      length(setsubtract(
        concat(
          [for suffix in ["DB_PASSWORD", "MIGRATION_PASSWORD", "TLS_CERTIFICATE", "TLS_KEY", "TLS_CA", "RDS_CA", "QA_JWT_KEY"] : "${upper(key)}_${suffix}"],
          contains(service.uses, "catalog") ? ["CATALOG_TLS_CA"] : [],
          contains(service.uses, "rabbitmq") ? ["RABBITMQ_PASSWORD"] : []
        ),
        jsondecode(aws_ecs_task_definition.service[key].container_definitions)[0].secrets[*].name
      )) == 0
    ])
    error_message = "A service misses a secret that its qa profile requires."
  }

  assert {
    condition = toset([for key, environment in local.environments : key if lookup(environment, "${upper(key)}_EVENTS_ENABLED", "") == "true"]) == toset(
    ["inventory", "monitoring", "alert", "notification", "replenishment"])
    error_message = "Exactly five services use events."
  }

  assert {
    condition     = !strcontains(jsonencode(local.environments), "MANAGEMENT_ENDPOINTS")
    error_message = "QA must not expose the Prometheus endpoint."
  }

  assert {
    condition     = jsonencode([for name in sort(keys(aws_secretsmanager_secret.this)) : name if strcontains(jsonencode(local.environments), aws_secretsmanager_secret.this[name].arn)]) == "[]"
    error_message = "Secrets must be references for ECS, never plain variables."
  }
}

# tests/terraform/test_plans.py reads this plan and expects exactly one changed task definition.
run "one_new_digest" {
  command = plan

  module {
    source = "../../modules/platform"
  }

  variables {
    images = {
      product-catalog          = "sha256:9999999999999999999999999999999999999999999999999999999999999999"
      inventory-management     = "sha256:2222222222222222222222222222222222222222222222222222222222222222"
      identity-management      = "sha256:3333333333333333333333333333333333333333333333333333333333333333"
      expiration-management    = "sha256:4444444444444444444444444444444444444444444444444444444444444444"
      monitoring-management    = "sha256:5555555555555555555555555555555555555555555555555555555555555555"
      alert-management         = "sha256:6666666666666666666666666666666666666666666666666666666666666666"
      notification-management  = "sha256:7777777777777777777777777777777777777777777777777777777777777777"
      replenishment-management = "sha256:8888888888888888888888888888888888888888888888888888888888888888"
    }
  }
}

run "unknown_service" {
  command = plan

  module {
    source = "../../modules/platform"
  }

  variables {
    images = { billing = "sha256:1111111111111111111111111111111111111111111111111111111111111111" }
  }

  expect_failures = [var.images]
}

run "mutable_image" {
  command = plan

  module {
    source = "../../modules/platform"
  }

  variables {
    images = { product-catalog = "latest" }
  }

  expect_failures = [var.images]
}
