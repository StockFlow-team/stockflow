terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

resource "aws_security_group" "this" {
  name        = "${var.name_prefix}-web-sg"
  description = "StockFlow application server security group."
  vpc_id      = var.vpc_id

  tags = merge(var.tags, {
    Name = "${var.name_prefix}-web-sg"
  })
}

resource "aws_vpc_security_group_ingress_rule" "http" {
  count = var.public_web_ports ? 1 : 0

  security_group_id = aws_security_group.this.id

  description = "Allow public HTTP traffic."
  cidr_ipv4   = "0.0.0.0/0"
  from_port   = 80
  to_port     = 80
  ip_protocol = "tcp"

  tags = var.tags
}

resource "aws_vpc_security_group_ingress_rule" "https" {
  count = var.public_web_ports ? 1 : 0

  security_group_id = aws_security_group.this.id

  description = "Allow public HTTPS traffic."
  cidr_ipv4   = "0.0.0.0/0"
  from_port   = 443
  to_port     = 443
  ip_protocol = "tcp"

  tags = var.tags
}

# Production created these rules before they had a count.
moved {
  from = aws_vpc_security_group_ingress_rule.http
  to   = aws_vpc_security_group_ingress_rule.http[0]
}

moved {
  from = aws_vpc_security_group_ingress_rule.https
  to   = aws_vpc_security_group_ingress_rule.https[0]
}

resource "aws_vpc_security_group_egress_rule" "outbound" {
  security_group_id = aws_security_group.this.id

  description = "Allow outbound IPv4 connectivity."
  cidr_ipv4   = "0.0.0.0/0"
  ip_protocol = "-1"

  tags = var.tags
}
