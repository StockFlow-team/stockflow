output "instance_id" {
  description = "StockFlow EC2 instance identifier."
  value       = aws_instance.this.id
}

output "instance_type" {
  description = "StockFlow EC2 instance type."
  value       = aws_instance.this.instance_type
}

output "private_ip" {
  description = "Private IPv4 address of the server."
  value       = aws_instance.this.private_ip
}

output "ami_id" {
  description = "AMI used by the server."
  value       = aws_instance.this.ami
}

output "root_volume_id" {
  description = "Identifier of the root EBS volume."
  value       = aws_instance.this.root_block_device[0].volume_id
}

output "elastic_ip_association_id" {
  description = "Elastic IP association identifier."
  value       = aws_eip_association.this.id
}
