
output "environment" {
  description = "StockFlow deployment environment."
  value       = local.environment
}

output "aws_region" {
  description = "Configured AWS region."
  value       = var.aws_region
}

output "planned_vpc_cidr" {
  description = "Planned network CIDR for the environment."
  value       = local.vpc_cidr
}

output "public_subnet_ids" {
  description = "Subnets with a direct route to the Internet Gateway."
  value       = [module.networking.public_subnet_id]
}

output "security_group_ids" {
  description = "Security groups attached to the application server."
  value       = [module.security.security_group_id]
}
