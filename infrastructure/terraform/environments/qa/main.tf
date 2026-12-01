
locals {
  environment = basename(abspath(path.root))

  environment_cidrs = {
    qa         = "10.10.0.0/16"
    production = "10.20.0.0/16"
  }

  vpc_cidr = local.environment_cidrs[local.environment]

  common_tags = {
    Project     = var.project_name
    Environment = local.environment
    ManagedBy   = "Terraform"
  }
}
