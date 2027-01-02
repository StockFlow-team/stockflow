# What the state of production contains since STF-22, before the platform module existed.
# Its security group comes from a copy of the previous module, whose rules had no count.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

module "networking" {
  source             = "../../../../modules/networking/vpc"
  name_prefix        = "stockflow-production"
  vpc_cidr           = "10.20.0.0/16"
  public_subnet_cidr = "10.20.1.0/24"
  tags               = local.tags
}

module "security" {
  source      = "./security"
  name_prefix = "stockflow-production"
  vpc_id      = module.networking.vpc_id
  tags        = local.tags
}

module "public_ip" {
  source = "../../../../modules/networking/elastic-ip"
  name   = "stockflow-production-eip"
  tags   = local.tags
}

module "compute" {
  source                   = "../../../../modules/compute/ec2"
  name_prefix              = "stockflow-production"
  ami_id                   = "ami-0ba6f88277b01a779"
  instance_type            = "t3.medium"
  subnet_id                = module.networking.public_subnet_id
  security_group_ids       = [module.security.security_group_id]
  iam_instance_profile     = "LabInstanceProfile"
  key_name                 = "vockey"
  root_volume_size         = 30
  elastic_ip_allocation_id = module.public_ip.allocation_id
  user_data                = null
  tags                     = local.tags
}

locals {
  tags = {
    Project     = "stockflow"
    Environment = "production"
    ManagedBy   = "Terraform"
  }
}

output "instance_id" {
  value = module.compute.instance_id
}

output "public_ip" {
  value = module.public_ip.public_ip
}
