variable "name" {
  description = "Name assigned to the Elastic IP resource."
  type        = string
}

variable "tags" {
  description = "Additional resource tags."
  type        = map(string)
  default     = {}
}
