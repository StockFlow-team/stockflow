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

  repositories = merge(local.ecr_repositories, local.extended_repositories)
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

# First review only registry additions. Never import or expire a release tag.
variable "extended_registry_enabled" {
  description = "Keep both STF-41 repositories enabled after the first reviewed QA plan."
  type        = bool
  nullable    = false
  default     = false

  validation {
    condition     = !var.extended_registry_enabled || (var.web_enabled && local.catalog_online && local.inventory_online)
    error_message = "Keep the existing QA web, Catalog and Inventory deployment inputs."
  }
}

locals {
  extended_repositories = {
    for key, service in local.extended_definitions : service.repository => { tags = service.tags }
    if var.extended_registry_enabled
  }
}

resource "aws_ecr_lifecycle_policy" "extended" {
  for_each   = local.extended_repositories
  repository = module.container_registry.repository_names[each.key]
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Retain all immutable releases and expire untagged uploads after 30 days"
      selection    = { tagStatus = "untagged", countType = "sinceImagePushed", countUnit = "days", countNumber = 30 }
      action       = { type = "expire" }
    }]
  })
}
