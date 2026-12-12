output "service_name" {
  description = "Private ECS service name."
  value       = aws_ecs_service.this.name
}

output "task_definition_arn" {
  description = "Pinned task definition revision."
  value       = aws_ecs_task_definition.this.arn
}
