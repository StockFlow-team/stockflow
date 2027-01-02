variable "name_prefix" {
  description = "Prefix assigned to compute resources."
  type        = string
}

variable "ami_id" {
  description = "Approved Amazon Linux 2023 AMI identifier."
  type        = string
}

variable "instance_type" {
  description = "EC2 instance type."
  type        = string
  default     = "t3.medium"
}

variable "subnet_id" {
  description = "Subnet where the EC2 instance will be deployed."
  type        = string
}

variable "security_group_ids" {
  description = "Security groups assigned to the EC2 instance."
  type        = list(string)
}

variable "iam_instance_profile" {
  description = "Existing IAM instance profile."
  type        = string
}

variable "key_name" {
  description = "Existing EC2 key pair name."
  type        = string
}

variable "root_volume_size" {
  description = "Root EBS volume size in GiB."
  type        = number
  default     = 30
}

variable "elastic_ip_allocation_id" {
  description = "Existing Elastic IP allocation identifier."
  type        = string
}

variable "user_data" {
  description = "Script of the first boot. It must not contain secrets."
  type        = string
}

variable "tags" {
  description = "Additional resource tags."
  type        = map(string)
  default     = {}
}
