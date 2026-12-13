# Offline shape checks. No provider calls, provisioners or remote state.
mock_provider "aws" {}

# Only the two STF-30 addresses have declarative imports in the real root.
override_resource {
  target = module.container_registry.aws_ecr_repository.this["stockflow/product-catalog"]
  values = { repository_url = "020096734544.dkr.ecr.us-east-1.amazonaws.com/stockflow/product-catalog" }
}
override_resource {
  target = module.container_registry.aws_ecr_repository.this["stockflow/inventory-management"]
  values = { repository_url = "020096734544.dkr.ecr.us-east-1.amazonaws.com/stockflow/inventory-management" }
}

variables {
  catalog = {
    approved_image_digest  = "sha256:69e5b318d167256d728d9bc4abbad38f09c78665e6cc8fc32f0197faabf1042a"
    academy_allows_labrole = true
  }
  inventory                 = {}
  web_enabled               = true
  web_bucket_name           = "stockflow-qa-web-b28d3122d5824b5837f3c1b043"
  extended_registry_enabled = true
}

run "registry_only" {
  command = plan

  assert {
    condition = (
      length(aws_ecr_lifecycle_policy.extended) == 2 && length(module.extended) == 0 &&
      length(aws_db_instance.extended) == 0 && length(aws_apigatewayv2_route.extended) == 0 &&
      length(aws_lb_target_group.web_api) == 2
    )
    error_message = "Repository preparation must not activate new workloads or routes."
  }
}

run "private_services" {
  command = plan

  variables {
    extended = {
      source_commit          = "0000000000000000000000000000000000000001"
      run_id                 = "1"
      attempt                = 1
      academy_allows_labrole = true
      approved_digests = {
        identity   = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        expiration = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
      }
    }
  }

  override_data {
    target = data.aws_ecr_image.extended["identity"]
    values = { image_digest = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" }
  }
  override_data {
    target = data.aws_ecr_image.extended["expiration"]
    values = { image_digest = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
  }

  assert {
    condition = (
      length(module.extended) == 2 && length(aws_db_instance.extended) == 2 &&
      length(aws_secretsmanager_secret.extended) == 6 && length(terraform_data.extended_init) == 2 &&
      length(aws_vpc_endpoint.workload) == 4 && length(aws_lb_target_group.web_api) == 4 &&
      length(aws_apigatewayv2_route.extended) == 11 && length(aws_apigatewayv2_route.web) == 7 &&
      alltrue([for db in aws_db_instance.extended : db.storage_encrypted && db.deletion_protection && !db.publicly_accessible]) &&
      !contains(keys(local.extended_secret_refs.identity), "CATALOG_TLS_CA") &&
      contains(keys(local.extended_secret_refs.expiration), "CATALOG_TLS_CA")
    )
    error_message = "Check QA isolation, private database settings, shared endpoints and REST routing."
  }
}
