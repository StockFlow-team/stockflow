locals {
  groups = toset(["catalog", "inventory", "catalog-db", "inventory-db"])
  connections = {
    catalog-db   = { source = "catalog", target = "catalog-db", port = 5432 }
    inventory-db = { source = "inventory", target = "inventory-db", port = 5432 }
    grpc         = { source = "inventory", target = "catalog", port = 9091 }
  }
}

resource "aws_security_group" "this" {
  for_each = local.groups

  name        = "${var.name_prefix}-${each.key}-sg"
  description = "Private StockFlow ${each.key} traffic"
  vpc_id      = var.vpc_id
  tags        = merge(var.tags, { Name = "${var.name_prefix}-${each.key}-sg" })
}

resource "aws_vpc_security_group_ingress_rule" "peer" {
  for_each = local.connections

  security_group_id            = aws_security_group.this[each.value.target].id
  referenced_security_group_id = aws_security_group.this[each.value.source].id
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = var.tags
}

resource "aws_vpc_security_group_egress_rule" "peer" {
  for_each = local.connections

  security_group_id            = aws_security_group.this[each.value.source].id
  referenced_security_group_id = aws_security_group.this[each.value.target].id
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = var.tags
}
