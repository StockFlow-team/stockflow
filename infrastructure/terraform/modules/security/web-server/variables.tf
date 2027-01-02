variable "name_prefix" {
  description = "Prefix assigned to security resources."
  type        = string
}

variable "vpc_id" {
  description = "VPC identifier for the security group."
  type        = string
}

variable "public_web_ports" {
  description = "Open ports 80 and 443 to the Internet."
  type        = bool
}

variable "tags" {
  description = "Additional resource tags."
  type        = map(string)
  default     = {}
}
