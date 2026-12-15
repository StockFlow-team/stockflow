variable "web_enabled" {
  description = "Expose the QA web build and authenticated REST paths on a single AWS HTTPS origin."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.web_enabled || (
      var.inventory != null && try(var.catalog.approved_image_digest, null) != null &&
      local.environment == "qa" && var.aws_region == "us-east-1" && terraform.workspace == "default"
    )
    error_message = "Enable the web origin only with the existing QA Catalog and Inventory inputs."
  }
}

locals {
  web_name    = "stockflow-qa-web"
  web_tags    = merge(local.common_tags, { Service = "web", Ticket = "STF-32" })
  web_subnets = var.web_enabled ? values(module.ecs_foundation.application_subnet_ids) : []

  # The build uses absolute asset paths. Only the site root resolves to the SPA.
  web_routes = var.web_enabled ? {
    "GET /"                       = "index"
    "GET /index.html"             = "index"
    "GET /assets/{file+}"         = "static"
    "GET /favicon.svg"            = "static"
    "GET /icons.svg"              = "static"
    "ANY /api/catalog/{proxy+}"   = "api"
    "ANY /api/inventory/{proxy+}" = "api"
  } : {}
}

resource "aws_apigatewayv2_api" "web" {
  count         = var.web_enabled ? 1 : 0
  name          = local.web_name
  protocol_type = "HTTP"
  tags          = local.web_tags
}

resource "aws_apigatewayv2_vpc_link" "web" {
  count              = var.web_enabled ? 1 : 0
  name               = local.web_name
  subnet_ids         = local.web_subnets
  security_group_ids = [aws_security_group.web["link"].id]
  tags               = local.web_tags
}

# API Gateway terminates public TLS. The only HTTP hop is the private VPC
# link to the internal ALB. ECS services and S3 receive HTTPS.
resource "aws_apigatewayv2_integration" "web" {
  for_each = var.web_enabled ? toset(["index", "static", "api"]) : toset([])

  api_id                 = aws_apigatewayv2_api.web[0].id
  integration_type       = "HTTP_PROXY"
  integration_method     = "ANY"
  integration_uri        = aws_lb_listener.web[0].arn
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.web[0].id
  payload_format_version = "1.0"

  # Preserve the original method, query string, body and bearer header.
  request_parameters = {
    "overwrite:path" = each.key == "index" ? "/index.html" : "$request.path"
  }

  dynamic "response_parameters" {
    for_each = each.key == "api" ? [200, 201, 204, 400, 401, 403, 404, 405, 409, 415, 422, 429, 500, 502, 503, 504] : []
    content {
      status_code = response_parameters.value
      mappings    = { "overwrite:header.Cache-Control" = "no-store" }
    }
  }
}

resource "aws_apigatewayv2_route" "web" {
  for_each  = local.web_routes
  api_id    = aws_apigatewayv2_api.web[0].id
  route_key = each.key
  target    = "integrations/${aws_apigatewayv2_integration.web[each.value].id}"
}

resource "aws_apigatewayv2_stage" "web" {
  count       = var.web_enabled ? 1 : 0
  api_id      = aws_apigatewayv2_api.web[0].id
  name        = "$default"
  auto_deploy = true
  tags        = local.web_tags

  depends_on = [
    aws_apigatewayv2_route.web,
    aws_lb_listener_rule.web_static,
    module.catalog,
    module.inventory
  ]
}

output "web_url" {
  description = "Public QA HTTPS origin for the SPA and REST APIs."
  value       = one(aws_apigatewayv2_api.web[*].api_endpoint)
}

output "web_bucket" {
  description = "Private upload destination for the verified stockflow-web-build artifact."
  value       = var.web_enabled ? var.web_bucket_name : null
}

# Keep the new public paths closed until both ECS services reach steady state.
resource "aws_apigatewayv2_route" "extended" {
  for_each = var.extended == null ? toset([]) : toset([
    "POST /api/identity/register",
    "POST /api/identity/login",
    "GET /api/identity/me",
    "POST /api/expiration/batches",
    "GET /api/expiration/batches",
    "GET /api/expiration/batches/{id}",
    "PUT /api/expiration/batches/{id}",
    "POST /api/expiration/batches/{id}/close",
    "GET /api/expiration/summary",
    "GET /api/expiration/settings",
    "PUT /api/expiration/settings",
  ])
  api_id    = aws_apigatewayv2_api.web[0].id
  route_key = each.key
  target    = "integrations/${aws_apigatewayv2_integration.web["api"].id}"

  depends_on = [module.extended]
}
