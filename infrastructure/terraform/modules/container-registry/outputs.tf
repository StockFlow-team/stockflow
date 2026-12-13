output "repository_names" {
  description = "Private repository names keyed by full repository name."
  value       = { for name, repo in aws_ecr_repository.this : name => repo.name }
}

output "repository_urls" {
  description = "Registry endpoints keyed by full repository name."
  value       = { for name, repo in aws_ecr_repository.this : name => repo.repository_url }
}

output "repository_arns" {
  description = "Repository ARNs keyed by full repository name."
  value       = { for name, repo in aws_ecr_repository.this : name => repo.arn }
}
