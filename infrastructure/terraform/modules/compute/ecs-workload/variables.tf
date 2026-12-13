variable "cluster_arn" {
  description = "Existing ECS cluster ARN."
  type        = string
}

variable "name" {
  description = "Service and container name."
  type        = string
}

variable "family" {
  description = "Task definition family."
  type        = string
}

variable "execution_role_arn" {
  description = "Existing execution role for the Fargate agent."
  type        = string
}

variable "log_group_name" {
  description = "Pre-created CloudWatch Logs group."
  type        = string
}

variable "region" {
  description = "Region for log delivery."
  type        = string
}

variable "subnet_id" {
  description = "Private application subnet in the selected zone."
  type        = string
}

variable "security_group_id" {
  description = "Dedicated task security group."
  type        = string
}

variable "ports" {
  description = "Private TCP listeners."
  type        = map(number)
}

variable "load_balancer" {
  description = "Optional private target group managed by ECS for a named container port."
  type = object({
    target_group_arn = string
    port_name        = string
  })
  default = null
}

variable "additional_load_balancers" {
  description = "Additional ECS registrations that keep the existing private listener attached."
  type = list(object({
    target_group_arn = string
    port_name        = string
  }))
  default = []
}

variable "tags" {
  description = "Workload ownership."
  type        = map(string)
}

variable "environment" {
  description = "Non-secret application settings."
  type        = map(string)
}

variable "health_check" {
  description = "In-container health command."
  type        = list(string)
}

variable "desired_count" {
  description = "One running replica or zero when suspended."
  type        = number
  validation {
    condition     = contains([0, 1], var.desired_count)
    error_message = "Choose zero or one replica."
  }
}

variable "image" {
  description = "Immutable ECR executable image reference."
  type        = string
  validation {
    condition     = can(regex("^[0-9]{12}\\.dkr\\.ecr\\.[a-z0-9-]+\\.amazonaws\\.com/[a-z0-9._/-]+@sha256:[a-f0-9]{64}$", var.image))
    error_message = "An ECR repository and SHA-256 digest are required."
  }
}

variable "secret_refs" {
  description = "Secrets Manager references only, optionally selecting a JSON key."
  type        = map(string)
  validation {
    condition = alltrue([for arn in values(var.secret_refs) :
      can(regex("^arn:aws:secretsmanager:[a-z0-9-]+:[0-9]{12}:secret:[a-zA-Z0-9_+=.@/-]+-[a-zA-Z0-9]{6}(:[a-zA-Z0-9_]+::)?$", arn))
    ])
    error_message = "Supply full secret ARNs without secret values."
  }
}
