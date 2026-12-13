output "cluster_name" {
  description = "ECS cluster name."
  value       = aws_ecs_cluster.this.name
}

output "cluster_arn" {
  description = "ECS cluster ARN."
  value       = aws_ecs_cluster.this.arn
}

output "application_subnet_ids" {
  description = "Application subnets keyed by zone ID."
  value = {
    for zone in var.zones : zone => aws_subnet.private["application-${zone}"].id
  }
}

output "database_subnet_ids" {
  description = "Database subnets keyed by zone ID."
  value = {
    for zone in var.zones : zone => aws_subnet.private["database-${zone}"].id
  }
}

output "route_table_ids" {
  description = "Private route tables keyed by tier."
  value       = { for tier, table in aws_route_table.private : tier => table.id }
}

output "security_group_ids" {
  description = "Security groups keyed by workload or database."
  value       = { for group, sg in aws_security_group.this : group => sg.id }
}
