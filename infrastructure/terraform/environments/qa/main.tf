# The same file in every environment. Only settings.json, the backend and the moved blocks differ.
terraform {
  required_version = ">= 1.11.0, < 2.0.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  backend "s3" {}
}

locals {
  settings = jsondecode(file("${path.module}/settings.json"))
}

# The credentials come from the environment: AWS_PROFILE on a computer, or the variables of a workflow.
provider "aws" {
  region              = local.settings.region
  allowed_account_ids = [local.settings.account_id]

  default_tags {
    tags = {
      Project     = "stockflow"
      Environment = local.settings.environment
      ManagedBy   = "Terraform"
    }
  }
}

variable "images" {
  description = "Image digest of each service. publish.py writes it to images.auto.tfvars.json. Empty creates only the base."
  type        = map(string)
  default     = {}
}

variable "python" {
  description = "Command that starts Python 3 for the initialization script."
  type        = list(string)
  default     = ["python"]
}

module "platform" {
  source = "../../modules/platform"

  settings = local.settings
  images   = var.images
  python   = var.python
}

output "web_url" {
  description = "Public HTTPS address of the web application and the APIs."
  value       = module.platform.web_url
}

output "instance_id" {
  description = "Server that runs the brokers."
  value       = module.platform.instance_id
}

output "public_ip" {
  description = "Static address of the server."
  value       = module.platform.public_ip
}

output "broker_script" {
  description = "Script that installs the brokers, for brokers.py."
  value       = module.platform.broker_script
}

output "services" {
  description = "Image digest of each deployed service."
  value       = module.platform.services
}
