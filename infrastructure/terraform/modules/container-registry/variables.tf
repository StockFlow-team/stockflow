variable "repositories" {
  description = "Existing private repositories keyed by full ECR name. Supply their exact resource tags."
  type = map(object({
    tags = map(string)
  }))
  nullable = false

  validation {
    condition = length(var.repositories) > 0 && alltrue([
      for name, repository in var.repositories :
      length(name) >= 2 && length(name) <= 256 &&
      can(regex("^[a-z0-9]+([._/-][a-z0-9]+)*$", name)) && repository.tags != null
    ])
    error_message = "Provide full lowercase repository names and an explicit tag map for every repository."
  }
}
