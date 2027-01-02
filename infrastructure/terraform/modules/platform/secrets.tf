# Terraform owns only the secret itself. The script writes each value directly to Secrets Manager,
# so no value reaches the state, a plan or a log.
locals {
  # The kind tells the script what to generate. The host is the name of the certificate.
  secrets = merge(
    { for pair in setproduct(keys(var.services), ["app", "flyway"]) : "${pair[0]}/${pair[1]}" => { kind = "database", host = null } },
    { for key in keys(var.services) : "${key}/tls" => { kind = "certificate", host = "${key}.${local.domain}" } },
    {
      "shared/jwt"       = { kind = "key", host = null }
      "brokers/rabbitmq" = { kind = "password", host = null }
      "brokers/mail"     = { kind = "certificate", host = "mail.${local.domain}" }
    }
  )
  deploy_script = abspath("${path.module}/../../../scripts/deploy/initialize.py")
}

resource "aws_secretsmanager_secret" "this" {
  for_each = local.secrets

  name                    = "stockflow/${local.environment}/${each.key}"
  recovery_window_in_days = 7
  tags                    = local.tags

  lifecycle {
    prevent_destroy = true
  }
}

# It fills only the secrets that are still empty, so repeating it is safe.
resource "terraform_data" "secrets" {
  triggers_replace = { for name, secret in aws_secretsmanager_secret.this : name => secret.arn }

  provisioner "local-exec" {
    interpreter = concat(var.python, [local.deploy_script])
    command     = "secrets"
    quiet       = true
    environment = {
      PLATFORM_SPEC = jsonencode({
        account_id = var.settings.account_id
        region     = local.region
        secrets = { for name, secret in local.secrets : name => merge(secret, {
          arn = aws_secretsmanager_secret.this[name].arn
        }) }
      })
    }
  }
}
