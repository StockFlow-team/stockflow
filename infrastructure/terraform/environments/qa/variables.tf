
variable "aws_region" {
  description = "AWS region used by StockFlow."
  type        = string
  default     = "us-east-1"
}

variable "project_name" {
  description = "Name of the StockFlow project."
  type        = string
  default     = "stockflow"
}
