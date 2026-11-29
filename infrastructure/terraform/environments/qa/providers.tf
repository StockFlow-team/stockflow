locals {
  aws_profiles = {
    qa         = "stockflow-qa"
    production = "stockflow-prod"
  }

  aws_account_ids = {
    qa         = "020096734544"
    production = "845134731814"
  }
}

provider "aws" {
  region  = var.aws_region
  profile = local.aws_profiles[local.environment]

  allowed_account_ids = [
    local.aws_account_ids[local.environment]
  ]

  default_tags {
    tags = local.common_tags
  }
}
