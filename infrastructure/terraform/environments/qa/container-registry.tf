locals {
  # Preserve the original STF-30 tags, including casing, over provider defaults.
  ecr_repositories = {
    for name in ["stockflow/product-catalog", "stockflow/inventory-management"] : name => {
      tags = {
        Project     = "StockFlow"
        Environment = "QA"
        ManagedBy   = "STF-30"
      }
    }
  }
}

module "container_registry" {
  source = "../../modules/container-registry"

  repositories = local.ecr_repositories
}

# Existing repositories only. Review import IDs and resource changes before apply.
import {
  for_each = local.ecr_repositories
  to       = module.container_registry.aws_ecr_repository.this[each.key]
  id       = each.key
}

output "ecr_repository_names" {
  description = "Private ECR repository names by full name."
  value       = module.container_registry.repository_names
}

output "ecr_repository_urls" {
  description = "Private ECR repository URLs by full name."
  value       = module.container_registry.repository_urls
}

output "ecr_repository_arns" {
  description = "Private ECR repository ARNs by full name."
  value       = module.container_registry.repository_arns
}
