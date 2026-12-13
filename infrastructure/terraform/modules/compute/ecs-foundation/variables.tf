variable "name_prefix" {
  description = "Project and environment prefix."
  type        = string
}

variable "vpc_id" {
  description = "Existing environment VPC identifier."
  type        = string
}

variable "vpc_cidr" {
  description = "Existing environment IPv4 /16."
  type        = string

  validation {
    condition     = can(cidrnetmask(var.vpc_cidr)) && endswith(var.vpc_cidr, "/16")
    error_message = "Provide the existing IPv4 /16."
  }
}

variable "zones" {
  description = "Ordered pair of distinct availability zone IDs."
  type        = list(string)

  validation {
    condition     = length(var.zones) == 2 && length(distinct(var.zones)) == 2
    error_message = "Choose two distinct availability zone IDs."
  }
}

variable "tags" {
  description = "Environment ownership tags."
  type        = map(string)
}
