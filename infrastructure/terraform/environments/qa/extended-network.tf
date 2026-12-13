resource "aws_security_group" "extended_task" {
  for_each    = local.extended_services
  name        = each.value.family
  description = "Private Fargate tasks for ${each.value.service}"
  vpc_id      = module.networking.vpc_id
  tags        = each.value.tags
}

resource "aws_security_group" "extended_db" {
  for_each    = local.extended_services
  name        = "${each.value.family}-db"
  description = "Private PostgreSQL for ${each.value.service}"
  vpc_id      = module.networking.vpc_id
  tags        = each.value.tags
}

locals {
  extended_connections = merge(
    { for key, service in local.extended_services : "${key}-db" => {
      source = aws_security_group.extended_task[key].id
      target = aws_security_group.extended_db[key].id
      port   = 5432
      tags   = service.tags
    } },
    var.extended == null ? {} : {
      expiration-grpc = {
        source = aws_security_group.extended_task["expiration"].id
        target = aws_security_group.catalog_grpc[0].id
        port   = 9091
        tags   = local.extended_services["expiration"].tags
      }
    }
  )
}

resource "aws_vpc_security_group_ingress_rule" "extended" {
  for_each                     = local.extended_connections
  security_group_id            = each.value.target
  referenced_security_group_id = each.value.source
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = each.value.tags
}

resource "aws_vpc_security_group_egress_rule" "extended" {
  for_each                     = local.extended_connections
  security_group_id            = each.value.source
  referenced_security_group_id = each.value.target
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = each.value.tags
}

resource "aws_vpc_security_group_egress_rule" "extended_https" {
  for_each                     = local.extended_services
  security_group_id            = aws_security_group.extended_task[each.key].id
  referenced_security_group_id = aws_security_group.workload_endpoints[0].id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  tags                         = each.value.tags
}

resource "aws_vpc_security_group_egress_rule" "extended_layers" {
  for_each          = local.extended_services
  security_group_id = aws_security_group.extended_task[each.key].id
  prefix_list_id    = aws_vpc_endpoint.layers[0].prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  tags              = each.value.tags
}
