output "vpc_id" {
  description = "Identifier of the StockFlow VPC."
  value       = aws_vpc.this.id
}

output "public_subnet_id" {
  description = "Identifier of the public subnet."
  value       = aws_subnet.public.id
}

output "internet_gateway_id" {
  description = "Identifier of the Internet Gateway."
  value       = aws_internet_gateway.this.id
}

output "public_route_table_id" {
  description = "Identifier of the public route table."
  value       = aws_route_table.public.id
}

output "availability_zone" {
  description = "Availability Zone of the public subnet."
  value       = aws_subnet.public.availability_zone
}
