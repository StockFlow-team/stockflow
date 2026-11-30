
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
