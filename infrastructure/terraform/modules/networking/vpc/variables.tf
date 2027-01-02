variable "name_prefix" {
  description = "Prefix assigned to networking resources."
  type        = string
}

variable "vpc_cidr" {
  description = "IPv4 CIDR block for the VPC."
  type        = string
}

variable "public_subnet_cidr" {
  description = "IPv4 CIDR block for the public subnet."
  type        = string
}

variable "public_zone_id" {
  description = "Availability zone ID of the public subnet. Null keeps the zone that AWS assigned to an existing subnet."
  type        = string
  default     = null
}

variable "tags" {
  description = "Additional resource tags."
  type        = map(string)
  default     = {}
}
