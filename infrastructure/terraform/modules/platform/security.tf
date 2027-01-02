# Every private connection is one entry here and becomes one outbound and one inbound rule.
locals {
  broker_ports = {
    kafka    = 9092
    rabbitmq = 5672
    mail     = 1025
  }

  connections = merge(
    {
      gateway-alb = {
        source = aws_security_group.entry["link"].id
        target = aws_security_group.entry["alb"].id
        port   = 80
      }
      alb-web = {
        source = aws_security_group.entry["alb"].id
        target = aws_security_group.entry["s3"].id
        port   = 443
      }
      grpc-catalog = {
        source = aws_security_group.grpc.id
        target = aws_security_group.service["catalog"].id
        port   = 9091
      }
    },
    merge([for key, service in var.services : merge(
      {
        "alb-${key}" = {
          source = aws_security_group.entry["alb"].id
          target = aws_security_group.service[key].id
          port   = service.port
        }
        "${key}-database" = {
          source = aws_security_group.service[key].id
          target = aws_security_group.database[key].id
          port   = 5432
        }
        "${key}-endpoints" = {
          source = aws_security_group.service[key].id
          target = aws_security_group.endpoints.id
          port   = 443
        }
      },
      { for need in service.uses : "${key}-${need}" => {
        source = aws_security_group.service[key].id
        target = need == "catalog" ? aws_security_group.grpc.id : module.security.security_group_id
        port   = need == "catalog" ? 9091 : local.broker_ports[need]
      } }
    )]...)
  )
}

resource "aws_security_group" "service" {
  for_each = var.services

  name        = "${local.prefix}-${each.value.name}"
  description = "Private Fargate tasks of ${each.value.name}"
  vpc_id      = module.networking.vpc_id
  tags        = local.service_tags[each.key]
}

resource "aws_security_group" "database" {
  for_each = var.services

  name        = "${local.prefix}-${each.value.name}-db"
  description = "Private PostgreSQL of ${each.value.name}"
  vpc_id      = module.networking.vpc_id
  tags        = local.service_tags[each.key]
}

resource "aws_security_group" "grpc" {
  name        = "${local.prefix}-catalog-grpc"
  description = "Private gRPC listener of Product Catalog"
  vpc_id      = module.networking.vpc_id
  tags        = local.tags
}

resource "aws_security_group" "endpoints" {
  name        = "${local.prefix}-endpoints"
  description = "TLS to the shared AWS service endpoints"
  vpc_id      = module.networking.vpc_id
  tags        = local.tags
}

resource "aws_security_group" "entry" {
  for_each = toset(["link", "alb", "s3"])

  name        = "${local.prefix}-web-${each.key}"
  description = "Private web traffic for ${each.key}"
  vpc_id      = module.networking.vpc_id
  tags        = local.tags
}

# The application server. Its only inbound rules are the brokers, and ports 80 and 443 where enabled.
module "security" {
  source = "../security/web-server"

  name_prefix      = local.prefix
  vpc_id           = module.networking.vpc_id
  public_web_ports = var.settings.server.public_web_ports
  tags             = local.tags
}

resource "aws_vpc_security_group_egress_rule" "private" {
  for_each = local.connections

  security_group_id            = each.value.source
  referenced_security_group_id = each.value.target
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = merge(local.tags, { Name = each.key })
}

resource "aws_vpc_security_group_ingress_rule" "private" {
  for_each = local.connections

  security_group_id            = each.value.target
  referenced_security_group_id = each.value.source
  ip_protocol                  = "tcp"
  from_port                    = each.value.port
  to_port                      = each.value.port
  tags                         = merge(local.tags, { Name = each.key })
}

# The server reads the secrets of the brokers through the private endpoint.
resource "aws_vpc_security_group_ingress_rule" "server_endpoints" {
  security_group_id            = aws_security_group.endpoints.id
  referenced_security_group_id = module.security.security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  tags                         = merge(local.tags, { Name = "server-endpoints" })
}

# ECR stores the image layers in S3.
resource "aws_vpc_security_group_egress_rule" "layers" {
  for_each = var.services

  security_group_id = aws_security_group.service[each.key].id
  prefix_list_id    = aws_vpc_endpoint.layers.prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  tags              = local.service_tags[each.key]
}
