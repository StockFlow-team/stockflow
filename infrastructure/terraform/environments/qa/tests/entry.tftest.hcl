# Public routes, private ports and names, for the settings of both environments.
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
}

variables {
  settings = jsondecode(file("settings.json"))
  python   = ["python", "-c", "pass"]
  images   = {}
}

run "qa" {
  command = plan

  module {
    source = "../../modules/platform"
  }

  # An example of every public route must match exactly one rule of the load balancer.
  assert {
    condition = alltrue([for route, integration in local.routes : integration != "api" ? true :
      length([for rule in local.path_rules : rule if
        can(regex(rule.pattern, replace(split(" ", route)[1], "{id}", "0b9f6c1e-6a1a-4a39-9a55-3f0f2f1f5c11")))
      ]) == 1
    ])
    error_message = "A public route does not reach exactly one service."
  }

  assert {
    condition = alltrue([for path in [
      "/actuator/health", "/actuator/prometheus", "/api/v1/products", "/api/alerts/", "/api/alertsX", "/api/catalog/actuator",
      "/api/catalog/products/../../actuator", "/api/inventory/items/..%2f..%2factuator", "/api/monitoring/actuator/health",
      "/api/replenishment/suggestions/1/delete", "/api/identity/users", "/api/notifications/a/b", "/swagger-ui.html"
    ] : length([for rule in local.path_rules : rule if can(regex(rule.pattern, path))]) == 0])
    error_message = "A private path reaches a service."
  }

  assert {
    condition     = length(distinct([for rule in local.path_rules : rule.priority])) == length(local.path_rules)
    error_message = "Two load balancer rules have the same priority."
  }

  assert {
    condition = (
      contains(keys(local.routes), "DELETE /api/monitoring/rules/{id}") &&
      contains(keys(local.routes), "DELETE /api/replenishment/targets/{id}") &&
      contains(keys(local.routes), "GET /api/alerts") && contains(keys(local.routes), "GET /api/notifications") &&
      contains([for mapping in aws_apigatewayv2_integration.web["api"].response_parameters : tonumber(mapping.status_code)], 204)
    )
    error_message = "The clients use DELETE, 204 answers and collections without a final slash."
  }

  assert {
    condition = (
      toset([for limit in aws_apigatewayv2_stage.web.route_settings : limit.route_key]) ==
      toset(["POST /api/identity/login", "POST /api/identity/register"]) &&
      alltrue([for limit in aws_apigatewayv2_stage.web.route_settings :
        limit.throttling_rate_limit < aws_apigatewayv2_stage.web.default_route_settings[0].throttling_rate_limit
      ])
    )
    error_message = "Login and registration need a stricter limit than the other routes."
  }

  # The brokers accept only the security groups of the services that use them.
  assert {
    condition = toset([for name, connection in local.connections : name if contains(values(local.broker_ports), connection.port)]) == toset([
      "inventory-kafka", "monitoring-kafka", "alert-kafka", "replenishment-kafka",
      "alert-rabbitmq", "notification-rabbitmq", "notification-mail"
    ])
    error_message = "A broker port is open to a service that does not need it."
  }

  assert {
    condition     = alltrue([for rule in aws_vpc_security_group_ingress_rule.private : rule.cidr_ipv4 == null && rule.cidr_ipv6 == null])
    error_message = "Every private port must accept a security group, never an address range."
  }

  assert {
    condition     = length(local.broker_script) < 16384
    error_message = "The first boot script has a limit of 16 KB."
  }

  assert {
    condition     = length(local.bucket) <= 63 && alltrue([for database in aws_db_instance.service : length(database.identifier) <= 63])
    error_message = "A name is too long."
  }

  assert {
    condition     = alltrue([for name in concat([aws_lb.web.name, aws_lb.grpc.name, aws_lb_target_group.grpc.name, aws_lb_target_group.static.name], [for group in aws_lb_target_group.service : group.name]) : length(name) <= 32])
    error_message = "Load balancers and target groups accept 32 characters."
  }
}

run "production" {
  command = plan

  module {
    source = "../../modules/platform"
  }

  variables {
    settings = jsondecode(file("../production/settings.json"))
  }

  assert {
    condition     = length(local.bucket) <= 63 && alltrue([for database in aws_db_instance.service : length(database.identifier) <= 63])
    error_message = "A name is too long."
  }

  assert {
    condition     = alltrue([for name in concat([aws_lb.web.name, aws_lb.grpc.name, aws_lb_target_group.grpc.name, aws_lb_target_group.static.name], [for group in aws_lb_target_group.service : group.name]) : length(name) <= 32])
    error_message = "Load balancers and target groups accept 32 characters."
  }

  assert {
    condition     = length(local.broker_script) < 16384
    error_message = "The first boot script has a limit of 16 KB."
  }
}
