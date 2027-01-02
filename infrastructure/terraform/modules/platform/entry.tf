# One public HTTPS origin: API Gateway -> VPC link -> private load balancer -> services and S3.
locals {
  bucket     = "${local.prefix}-web-${var.settings.account_id}"
  bucket_arn = "arn:aws:s3:::${local.bucket}"

  # The publication script uploads only these paths.
  web_objects = [for path in ["/index.html", "/assets/*", "/favicon.svg", "/icons.svg"] : "${local.bucket_arn}${path}"]

  # A path outside this list gets 404 from API Gateway, so nothing else reaches a service.
  routes = merge(
    {
      "GET /"               = "index"
      "GET /index.html"     = "index"
      "GET /assets/{file+}" = "static"
      "GET /favicon.svg"    = "static"
      "GET /icons.svg"      = "static"
    },
    { for route in flatten([for service in var.services : service.routes]) : route => "api" }
  )
  strict_routes = toset(flatten([for service in var.services : service.strict_routes]))

  # The port makes each priority stable, so a new service never moves the rules of the others.
  path_rules = merge([for key, service in var.services : {
    for index, path in service.paths : "${key}-${index}" => merge(path, {
      service  = key
      priority = (service.port - 8000) * 10 + index
    })
  }]...)
}

resource "aws_apigatewayv2_api" "web" {
  name          = "${local.prefix}-web"
  protocol_type = "HTTP"
  tags          = local.tags
}

resource "aws_apigatewayv2_vpc_link" "web" {
  name               = "${local.prefix}-web"
  subnet_ids         = local.application_subnet_ids
  security_group_ids = [aws_security_group.entry["link"].id]
  tags               = local.tags
}

# API Gateway ends the public TLS. The only plain HTTP hop is this private link.
resource "aws_apigatewayv2_integration" "web" {
  for_each = toset(["index", "static", "api"])

  api_id                 = aws_apigatewayv2_api.web.id
  integration_type       = "HTTP_PROXY"
  integration_method     = "ANY"
  integration_uri        = aws_lb_listener.web.arn
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.web.id
  payload_format_version = "1.0"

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
  for_each = local.routes

  api_id    = aws_apigatewayv2_api.web.id
  route_key = each.key
  target    = "integrations/${aws_apigatewayv2_integration.web[each.value].id}"
}

resource "aws_apigatewayv2_stage" "web" {
  api_id      = aws_apigatewayv2_api.web.id
  name        = "$default"
  auto_deploy = true
  tags        = local.tags

  # The limits are for the whole API, not for each client. Above them the answer is 429.
  default_route_settings {
    throttling_rate_limit  = var.settings.limits.api.rate
    throttling_burst_limit = var.settings.limits.api.burst
  }

  dynamic "route_settings" {
    for_each = local.strict_routes
    content {
      route_key              = route_settings.value
      throttling_rate_limit  = var.settings.limits.authentication.rate
      throttling_burst_limit = var.settings.limits.authentication.burst
    }
  }

  depends_on = [aws_apigatewayv2_route.web]
}

resource "aws_lb" "web" {
  name                       = "${local.short}-web"
  internal                   = true
  load_balancer_type         = "application"
  subnets                    = local.application_subnet_ids
  security_groups            = [aws_security_group.entry["alb"].id]
  drop_invalid_header_fields = true
  tags                       = local.tags
}

resource "aws_lb_listener" "web" {
  load_balancer_arn = aws_lb.web.arn
  port              = 80
  protocol          = "HTTP"
  tags              = local.tags

  routing_http_response_x_content_type_options_header_value = "nosniff"
  routing_http_response_x_frame_options_header_value        = "DENY"

  default_action {
    type = "fixed-response"
    fixed_response {
      content_type = "application/json"
      message_body = jsonencode({ message = "Not found" })
      status_code  = "404"
    }
  }
}

# ECS registers the address of each task. The load balancer does not verify the certificate.
resource "aws_lb_target_group" "service" {
  for_each = var.services

  name        = "${local.short}-${each.key}"
  vpc_id      = module.networking.vpc_id
  target_type = "ip"
  port        = each.value.port
  protocol    = "HTTPS"
  tags        = local.service_tags[each.key]

  health_check {
    protocol          = "HTTPS"
    path              = "/actuator/health/readiness"
    matcher           = "200"
    interval          = 15
    healthy_threshold = 2
  }
}

resource "aws_lb_listener_rule" "service" {
  for_each = local.path_rules

  listener_arn = aws_lb_listener.web.arn
  priority     = each.value.priority
  tags         = local.service_tags[each.value.service]

  condition {
    path_pattern {
      regex_values = [each.value.pattern]
    }
  }

  # The text after the prefix keeps the query string.
  transform {
    type = "url-rewrite"
    url_rewrite_config {
      rewrite {
        regex   = "^${each.value.prefix}(.*)$"
        replace = "${each.value.target}$1"
      }
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.service[each.value.service].arn
  }
}

# Academy denies reading the Object Lock configuration of a bucket, which the bucket resource needs.
# bootstrap.py creates the bucket, and Terraform manages who can read it.
resource "aws_s3_bucket_public_access_block" "web" {
  bucket                  = local.bucket
  block_public_acls       = true
  ignore_public_acls      = true
  block_public_policy     = true
  restrict_public_buckets = true

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_s3_bucket_policy" "web" {
  bucket = local.bucket
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "ReadThroughWebEndpoint"
        Effect    = "Allow"
        Principal = "*"
        Action    = "s3:GetObject"
        Resource  = local.web_objects
        Condition = { StringEquals = { "aws:SourceVpce" = aws_vpc_endpoint.web.id } }
      },
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [local.bucket_arn, "${local.bucket_arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      }
    ]
  })

  depends_on = [aws_s3_bucket_public_access_block.web]
}

# A load balancer needs fixed addresses, which only an interface endpoint gives to S3.
resource "aws_vpc_endpoint" "web" {
  vpc_id              = module.networking.vpc_id
  service_name        = "com.amazonaws.${local.region}.s3"
  vpc_endpoint_type   = "Interface"
  private_dns_enabled = false
  subnet_ids          = local.application_subnet_ids
  security_group_ids  = [aws_security_group.entry["s3"].id]
  tags                = merge(local.tags, { Name = "${local.prefix}-web-s3" })

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = "*"
      Action    = "s3:GetObject"
      Resource  = local.web_objects
    }]
  })
}

resource "aws_lb_target_group" "static" {
  name        = "${local.short}-static"
  target_type = "ip"
  vpc_id      = module.networking.vpc_id
  port        = 443
  protocol    = "HTTPS"
  tags        = local.tags

  # It becomes healthy when the web application is published.
  health_check {
    protocol          = "HTTPS"
    path              = "/${local.bucket}/index.html"
    matcher           = "200"
    healthy_threshold = 2
  }
}

# The endpoint has one network interface in each of the two subnets.
data "aws_network_interface" "static" {
  count = 2
  id    = sort(aws_vpc_endpoint.web.network_interface_ids)[count.index]
}

resource "aws_lb_target_group_attachment" "static" {
  count = 2

  target_group_arn = aws_lb_target_group.static.arn
  target_id        = data.aws_network_interface.static[count.index].private_ip
}

resource "aws_lb_listener_rule" "static" {
  listener_arn = aws_lb_listener.web.arn
  priority     = 10
  tags         = local.tags

  condition {
    path_pattern {
      regex_values = ["^/(index[.]html|favicon[.]svg|icons[.]svg|assets/.+)$"]
    }
  }

  condition {
    http_request_method {
      values = ["GET"]
    }
  }

  transform {
    type = "host-header-rewrite"
    host_header_rewrite_config {
      rewrite {
        regex   = "^.+$"
        replace = "${local.bucket}.s3.${local.region}.amazonaws.com"
      }
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.static.arn
  }
}
