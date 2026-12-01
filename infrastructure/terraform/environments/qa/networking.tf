module "networking" {
  source = "../../modules/networking/vpc"

  name_prefix        = "${var.project_name}-${local.environment}"
  vpc_cidr           = local.vpc_cidr
  public_subnet_cidr = cidrsubnet(local.vpc_cidr, 8, 1)

  tags = local.common_tags
}

output "vpc_id" {
  description = "StockFlow environment VPC identifier."
  value       = module.networking.vpc_id
}

output "public_subnet_id" {
  description = "StockFlow public subnet identifier."
  value       = module.networking.public_subnet_id
}

output "internet_gateway_id" {
  description = "StockFlow Internet Gateway identifier."
  value       = module.networking.internet_gateway_id
}

output "public_route_table_id" {
  description = "StockFlow public route table identifier."
  value       = module.networking.public_route_table_id
}

output "availability_zone" {
  description = "Availability Zone of the public subnet."
  value       = module.networking.availability_zone
}
