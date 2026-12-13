mock_provider "aws" {}

run "repository_contract" {
  command = plan

  variables {
    repositories = {
      "example/first"  = { tags = {} }
      "example/second" = { tags = { Owner = "example" } }
    }
  }

  assert {
    condition = alltrue([
      for name, repo in aws_ecr_repository.this :
      name == repo.name && repo.image_tag_mutability == "IMMUTABLE" &&
      !repo.force_delete && one(repo.encryption_configuration).encryption_type == "AES256" &&
      one(repo.image_scanning_configuration).scan_on_push &&
      repo.tags == var.repositories[name].tags
    ])
    error_message = "The repository contract must preserve tags, encryption, immutability and scanning."
  }

  assert {
    condition = (
      toset(keys(output.repository_names)) == toset(keys(var.repositories)) &&
      toset(keys(output.repository_urls)) == toset(keys(var.repositories)) &&
      toset(keys(output.repository_arns)) == toset(keys(var.repositories))
    )
    error_message = "All output maps must preserve repository keys."
  }
}

run "reject_missing_inventory" {
  command = plan

  variables {
    repositories = {}
  }

  expect_failures = [var.repositories]
}
