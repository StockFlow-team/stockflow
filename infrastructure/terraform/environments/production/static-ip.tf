module "public_ip" {
  source = "../../modules/networking/elastic-ip"

  name = "${var.project_name}-${local.environment}-eip"

  tags = local.common_tags
}

output "public_ip" {
  description = "Static public IPv4 address for the environment."
  value       = module.public_ip.public_ip
}

output "elastic_ip_allocation_id" {
  description = "Allocation ID of the environment Elastic IP."
  value       = module.public_ip.allocation_id
}
