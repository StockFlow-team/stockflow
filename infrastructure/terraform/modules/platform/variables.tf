variable "settings" {
  description = "Everything that differs between environments. Each root reads it from its settings.json."
  type = object({
    environment  = string
    account_id   = string
    region       = string
    vpc_cidr     = string
    zone_ids     = list(string)
    promote_from = optional(string)
    server = object({
      ami_id           = string
      instance_type    = string
      volume_gb        = number
      zone_id          = optional(string)
      public_web_ports = bool
    })
    database = object({
      instance_class      = string
      storage_gb          = number
      backup_days         = number
      deletion_protection = bool
    })
    task = object({
      cpu    = number
      memory = number
    })
    log_retention_days = number
    limits = object({
      api            = object({ rate = number, burst = number })
      authentication = object({ rate = number, burst = number })
    })
  })

  validation {
    condition     = can(regex("^[a-z]{2,12}$", var.settings.environment))
    error_message = "The environment name is part of AWS names with a limit of 32 characters. Use 2 to 12 lowercase letters."
  }

  validation {
    condition     = can(regex("^[0-9]{12}$", var.settings.account_id))
    error_message = "An AWS account ID has 12 digits."
  }

  validation {
    condition     = can(cidrnetmask(var.settings.vpc_cidr)) && endswith(var.settings.vpc_cidr, "/16")
    error_message = "Provide an IPv4 /16."
  }

  validation {
    condition     = length(distinct(var.settings.zone_ids)) == 2 && !contains(var.settings.zone_ids, "use1-az3")
    error_message = "Choose two availability zone IDs. API Gateway VPC links do not support use1-az3."
  }
}

variable "images" {
  description = "Image digest of each service, by service name. A service without a digest is not created."
  type        = map(string)
  nullable    = false

  validation {
    condition     = alltrue([for digest in values(var.images) : can(regex("^sha256:[0-9a-f]{64}$", digest))])
    error_message = "Every image is a digest such as sha256:<64 hexadecimal characters>."
  }

  validation {
    condition     = length(setsubtract(keys(var.images), [for service in var.services : service.name])) == 0
    error_message = "The images map names a service that does not exist."
  }
}

variable "python" {
  description = "Command that starts Python 3 with the packages of infrastructure/scripts/deploy/requirements.txt."
  type        = list(string)
  nullable    = false
}
