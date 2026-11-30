output "public_ip" {
  description = "Allocated public IPv4 address."
  value       = aws_eip.public.public_ip
}

output "allocation_id" {
  description = "Elastic IP allocation identifier."
  value       = aws_eip.public.id
}
