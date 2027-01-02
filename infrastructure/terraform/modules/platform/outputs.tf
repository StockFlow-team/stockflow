output "web_url" {
  description = "Public HTTPS address of the web application and the APIs."
  value       = aws_apigatewayv2_api.web.api_endpoint
}

output "instance_id" {
  description = "Server that runs the brokers."
  value       = module.compute.instance_id
}

output "public_ip" {
  description = "Static address of the server. It has no open ports in QA."
  value       = module.public_ip.public_ip
}

output "broker_script" {
  description = "Script that installs the brokers. brokers.py runs it again after a change. It has no secrets."
  value       = local.broker_script
}

output "services" {
  description = "Image digest of each deployed service."
  value       = { for key, service in local.deployed : service.name => var.images[service.name] }
}
