locals {
  tiers = { application = 10, database = 30 }
  subnets = merge([
    for tier, offset in local.tiers : {
      for index, zone in var.zones : "${tier}-${zone}" => {
        zone = zone
        tier = tier
        cidr = cidrsubnet(var.vpc_cidr, 8, offset + index)
      }
    }
  ]...)
}

resource "aws_subnet" "private" {
  for_each = local.subnets

  vpc_id                  = var.vpc_id
  availability_zone_id    = each.value.zone
  cidr_block              = each.value.cidr
  map_public_ip_on_launch = false

  tags = merge(var.tags, {
    Name = "${var.name_prefix}-${each.key}"
    Tier = each.value.tier
  })
}

# Only the implicit VPC-local route. Leave the public and main tables untouched.
resource "aws_route_table" "private" {
  for_each = local.tiers

  vpc_id = var.vpc_id
  tags = merge(var.tags, {
    Name = "${var.name_prefix}-${each.key}-rt"
    Tier = each.key
  })
}

resource "aws_route_table_association" "private" {
  for_each = local.subnets

  route_table_id = aws_route_table.private[each.value.tier].id
  subnet_id      = aws_subnet.private[each.key].id
}
