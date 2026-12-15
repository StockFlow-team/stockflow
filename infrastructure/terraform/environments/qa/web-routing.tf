locals {
  web_services = var.web_enabled ? merge({
    catalog = {
      port     = 8081
      priority = 10
      pattern  = "^/api/catalog/products(/[^/]+)?/?$"
      prefix   = "/api/v1"
    }
    inventory = {
      port     = 8082
      priority = 20
      pattern  = "^/api/inventory/(items|movements)(/[^/]+)?/?$"
      prefix   = "/api/v1/inventory"
    }
    }, var.extended == null ? {} : {
    identity = {
      port     = local.extended_definitions.identity.port
      priority = 40
      pattern  = "^/api/identity/(register|login|me)$"
      prefix   = "/api/v1/auth"
    }
    expiration = {
      port     = local.extended_definitions.expiration.port
      priority = 50
      pattern  = "^/api/expiration/(summary|settings)$"
      prefix   = "/api/v1/expiration"
    }
  }) : {}

  web_task_groups = merge(module.ecs_foundation.security_group_ids, {
    for name, group in aws_security_group.extended_task : name => group.id
  })

  # Each connection gets exactly one outbound and one inbound SG rule.
  web_connections = var.web_enabled ? merge({
    link = {
      source = aws_security_group.web["link"].id
      target = aws_security_group.web["alb"].id
      port   = 80
    }
    static = {
      source = aws_security_group.web["alb"].id
      target = aws_security_group.web["s3"].id
      port   = 443
    }
    }, { for name, service in local.web_services : name => {
      source = aws_security_group.web["alb"].id
      target = local.web_task_groups[name]
      port   = service.port
  } }) : {}
}

resource "aws_security_group" "web" {
  for_each = var.web_enabled ? toset(["link", "alb", "s3"]) : toset([])

  name        = "${local.web_name}-${each.key}"
  description = "StockFlow QA private web traffic for ${each.key}"
  vpc_id      = module.networking.vpc_id
  tags        = local.web_tags
}

resource "aws_vpc_security_group_egress_rule" "web" {
  for_each                     = local.web_connections
  security_group_id            = each.value.source
  referenced_security_group_id = each.value.target
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = local.web_tags
}

resource "aws_vpc_security_group_ingress_rule" "web" {
  for_each                     = local.web_connections
  security_group_id            = each.value.target
  referenced_security_group_id = each.value.source
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = local.web_tags
}

resource "aws_lb" "web" {
  count                      = var.web_enabled ? 1 : 0
  name                       = local.web_name
  internal                   = true
  load_balancer_type         = "application"
  subnets                    = local.web_subnets
  security_groups            = [aws_security_group.web["alb"].id]
  drop_invalid_header_fields = true
  tags                       = local.web_tags
}

resource "aws_lb_listener" "web" {
  count             = var.web_enabled ? 1 : 0
  load_balancer_arn = aws_lb.web[0].arn
  port              = 80
  protocol          = "HTTP"
  tags              = local.web_tags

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

  depends_on = [
    aws_vpc_security_group_egress_rule.web,
    aws_vpc_security_group_ingress_rule.web
  ]
}

# ECS owns task IP registration. Readiness stays private to the target groups.
resource "aws_lb_target_group" "web_api" {
  for_each    = local.web_services
  name        = "${local.web_name}-${each.key}"
  vpc_id      = module.networking.vpc_id
  target_type = "ip"
  port        = each.value.port
  protocol    = "HTTPS"
  tags        = local.web_tags

  health_check {
    protocol          = "HTTPS"
    path              = "/actuator/health/readiness"
    matcher           = "200"
    interval          = 15
    healthy_threshold = 2
  }
}

resource "aws_lb_listener_rule" "web_api" {
  for_each     = local.web_services
  listener_arn = aws_lb_listener.web[0].arn
  priority     = each.value.priority
  tags         = local.web_tags

  condition {
    path_pattern {
      regex_values = [each.value.pattern]
    }
  }

  # Mirror the development proxy without dropping pagination parameters.
  transform {
    type = "url-rewrite"
    url_rewrite_config {
      rewrite {
        regex   = "^/api/${each.key}/(.*)$"
        replace = "${each.value.prefix}/$1"
      }
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web_api[each.key].arn
  }
}

# Batches live directly under /api/v1. Keep the query string with the suffix.
resource "aws_lb_listener_rule" "expiration_batches" {
  count        = var.extended == null ? 0 : 1
  listener_arn = aws_lb_listener.web[0].arn
  priority     = 51
  tags         = local.web_tags

  condition {
    path_pattern {
      regex_values = ["^/api/expiration/batches(/[a-fA-F0-9-]+(/close)?)?$"]
    }
  }

  transform {
    type = "url-rewrite"
    url_rewrite_config {
      rewrite {
        regex   = "^/api/expiration/(.*)$"
        replace = "/api/v1/$1"
      }
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web_api["expiration"].arn
  }
}
