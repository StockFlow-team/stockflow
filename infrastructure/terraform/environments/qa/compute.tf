module "compute" {
  source = "../../modules/compute/ec2"

  name_prefix = "${var.project_name}-${local.environment}"

  ami_id        = local.compute_ami_id
  instance_type = "t3.medium"

  subnet_id = module.networking.public_subnet_id

  security_group_ids = [
    module.security.security_group_id
  ]

  iam_instance_profile = "LabInstanceProfile"
  key_name             = "vockey"

  root_volume_size = 30

  elastic_ip_allocation_id = module.public_ip.allocation_id

  tags = local.common_tags

  depends_on = [
    module.networking,
    module.security
  ]
}

output "instance_id" {
  description = "StockFlow application server instance identifier."
  value       = module.compute.instance_id
}

output "instance_type" {
  description = "StockFlow application server instance type."
  value       = module.compute.instance_type
}

output "private_ip" {
  description = "StockFlow application server private IP."
  value       = module.compute.private_ip
}

output "ami_id" {
  description = "AMI selected for the application server."
  value       = module.compute.ami_id
}

output "root_volume_id" {
  description = "StockFlow application server root volume."
  value       = module.compute.root_volume_id
}

output "elastic_ip_association_id" {
  description = "Elastic IP association identifier."
  value       = module.compute.elastic_ip_association_id
}
