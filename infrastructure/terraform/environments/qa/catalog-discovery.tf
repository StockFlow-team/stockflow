# Cloud Map namespace creation is unavailable in the learner lab. Keep the TLS
# name, let ECS register task IPs, and forward TCP without terminating TLS.
resource "aws_security_group" "catalog_grpc" {
  count       = local.inventory_enabled ? 1 : 0
  name        = "stockflow-qa-catalog-grpc-nlb"
  description = "Private Inventory to Catalog gRPC listener"
  vpc_id      = module.networking.vpc_id
  tags        = local.endpoint_tags
}

resource "aws_vpc_security_group_egress_rule" "inventory_to_nlb" {
  count                        = local.inventory_enabled ? 1 : 0
  security_group_id            = local.inventory_sgs.inventory
  referenced_security_group_id = aws_security_group.catalog_grpc[0].id
  ip_protocol                  = "tcp"
  from_port                    = 9091
  to_port                      = 9091
  tags                         = local.inventory_tags
}

resource "aws_vpc_security_group_ingress_rule" "nlb_from_inventory" {
  count                        = local.inventory_enabled ? 1 : 0
  security_group_id            = aws_security_group.catalog_grpc[0].id
  referenced_security_group_id = local.inventory_sgs.inventory
  ip_protocol                  = "tcp"
  from_port                    = 9091
  to_port                      = 9091
  tags                         = local.endpoint_tags
}

resource "aws_vpc_security_group_egress_rule" "nlb_to_catalog" {
  count                        = local.inventory_enabled ? 1 : 0
  security_group_id            = aws_security_group.catalog_grpc[0].id
  referenced_security_group_id = local.catalog_sgs.catalog
  ip_protocol                  = "tcp"
  from_port                    = 9091
  to_port                      = 9091
  tags                         = local.endpoint_tags
}

resource "aws_vpc_security_group_ingress_rule" "catalog_from_nlb" {
  count                        = local.inventory_enabled ? 1 : 0
  security_group_id            = local.catalog_sgs.catalog
  referenced_security_group_id = aws_security_group.catalog_grpc[0].id
  ip_protocol                  = "tcp"
  from_port                    = 9091
  to_port                      = 9091
  tags                         = local.catalog_tags
}

resource "aws_lb" "catalog_grpc" {
  count              = local.inventory_enabled ? 1 : 0
  name               = "stockflow-qa-catalog-grpc"
  internal           = true
  load_balancer_type = "network"
  subnets            = [local.catalog_subnet]
  security_groups    = [aws_security_group.catalog_grpc[0].id]
  tags               = local.endpoint_tags
}

resource "aws_lb_target_group" "catalog_grpc" {
  count       = local.inventory_enabled ? 1 : 0
  name        = "stockflow-qa-catalog-grpc"
  target_type = "ip"
  port        = 9091
  protocol    = "TCP"
  vpc_id      = module.networking.vpc_id
  tags        = local.endpoint_tags

  health_check {
    protocol          = "TCP"
    port              = "traffic-port"
    interval          = 10
    healthy_threshold = 2
  }
}

resource "aws_lb_listener" "catalog_grpc" {
  count             = local.inventory_enabled ? 1 : 0
  load_balancer_arn = aws_lb.catalog_grpc[0].arn
  port              = 9091
  protocol          = "TCP"
  tags              = local.endpoint_tags

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.catalog_grpc[0].arn
  }

  depends_on = [
    aws_vpc_security_group_egress_rule.nlb_to_catalog,
    aws_vpc_security_group_ingress_rule.catalog_from_nlb
  ]
}

resource "aws_route53_zone" "catalog_grpc" {
  count = local.inventory_enabled ? 1 : 0
  name  = local.catalog_grpc_host
  tags  = local.endpoint_tags

  vpc {
    vpc_id = module.networking.vpc_id
  }
}

resource "aws_route53_record" "catalog_grpc" {
  count   = local.inventory_enabled ? 1 : 0
  zone_id = aws_route53_zone.catalog_grpc[0].zone_id
  name    = local.catalog_grpc_host
  type    = "A"

  alias {
    name                   = aws_lb.catalog_grpc[0].dns_name
    zone_id                = aws_lb.catalog_grpc[0].zone_id
    evaluate_target_health = true
  }
}
