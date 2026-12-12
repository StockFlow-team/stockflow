module "ecs_foundation" {
  source = "../../modules/compute/ecs-foundation"

  name_prefix = "${var.project_name}-${local.environment}"
  vpc_id      = module.networking.vpc_id
  vpc_cidr    = local.vpc_cidr
  zones       = ["use1-az5", "use1-az4"]
  tags        = merge(local.common_tags, { Ticket = "STF-32" })
}

output "ecs_cluster_name" {
  description = "Permanent QA ECS cluster name."
  value       = module.ecs_foundation.cluster_name
}

output "ecs_cluster_arn" {
  description = "Permanent QA ECS cluster ARN."
  value       = module.ecs_foundation.cluster_arn
}

output "private_application_subnet_ids" {
  description = "Private application subnet IDs by availability zone ID."
  value       = module.ecs_foundation.application_subnet_ids
}

output "private_database_subnet_ids" {
  description = "Isolated database subnet IDs by availability zone ID."
  value       = module.ecs_foundation.database_subnet_ids
}

output "private_route_table_ids" {
  description = "Local-only route tables by tier."
  value       = module.ecs_foundation.route_table_ids
}

output "ecs_security_group_ids" {
  description = "Task and database security group IDs by domain."
  value       = module.ecs_foundation.security_group_ids
}
