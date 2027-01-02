locals {
  environment = var.settings.environment
  region      = var.settings.region
  prefix      = "stockflow-${local.environment}"
  # Load balancers and target groups accept 32 characters.
  short  = "sf-${local.environment}"
  domain = "${local.environment}.stockflow.internal"

  # The application and the databases share the first zone. The second one only completes
  # the pair that the load balancer and the database subnet group require.
  zone = var.settings.zone_ids[0]

  # Academy does not allow creating roles.
  lab_role = "arn:aws:iam::${var.settings.account_id}:role/LabRole"

  tags = {
    Project     = "stockflow"
    Environment = local.environment
    ManagedBy   = "Terraform"
  }

  service_tags = { for key, service in var.services : key => merge(local.tags, { Service = service.name }) }
}

module "networking" {
  source = "../networking/vpc"

  name_prefix        = local.prefix
  vpc_cidr           = var.settings.vpc_cidr
  public_subnet_cidr = cidrsubnet(var.settings.vpc_cidr, 8, 1)
  public_zone_id     = var.settings.server.zone_id
  tags               = local.tags
}

locals {
  subnets = merge([
    for tier, offset in { application = 10, database = 30 } : {
      for index, zone in var.settings.zone_ids : "${tier}-${zone}" => {
        tier = tier
        zone = zone
        cidr = cidrsubnet(var.settings.vpc_cidr, 8, offset + index)
      }
    }
  ]...)
  application_subnet_ids = [for zone in var.settings.zone_ids : aws_subnet.private["application-${zone}"].id]
}

resource "aws_subnet" "private" {
  for_each = local.subnets

  vpc_id                  = module.networking.vpc_id
  availability_zone_id    = each.value.zone
  cidr_block              = each.value.cidr
  map_public_ip_on_launch = false
  tags                    = merge(local.tags, { Name = "${local.prefix}-${each.key}", Tier = each.value.tier })
}

# Only the implicit local route. These subnets have no way to the Internet.
resource "aws_route_table" "private" {
  for_each = toset(["application", "database"])

  vpc_id = module.networking.vpc_id
  tags   = merge(local.tags, { Name = "${local.prefix}-${each.key}-rt", Tier = each.key })
}

resource "aws_route_table_association" "private" {
  for_each = local.subnets

  route_table_id = aws_route_table.private[each.value.tier].id
  subnet_id      = aws_subnet.private[each.key].id
}

# Academy denies Cloud Map namespaces, so every private name is a Route 53 record.
resource "aws_route53_zone" "internal" {
  name = local.domain
  tags = local.tags

  vpc {
    vpc_id = module.networking.vpc_id
  }
}
