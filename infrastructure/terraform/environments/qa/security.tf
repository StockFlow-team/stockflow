module "security" {
  source = "../../modules/security/web-server"

  name_prefix = "${var.project_name}-${local.environment}"
  vpc_id      = module.networking.vpc_id

  tags = local.common_tags
}

output "web_security_group_id" {
  description = "Security group assigned to the application server."
  value       = module.security.security_group_id
}
