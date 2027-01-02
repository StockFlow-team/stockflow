# Kafka, RabbitMQ and Mailpit run with Docker Compose on the application server.
# Academy stops and starts the instance between sessions. Its private address and its disk remain.
locals {
  docker_directory = "${path.module}/../../../docker"

  # The same image versions as the local environment.
  broker_images = {
    for name in ["KAFKA_IMAGE", "RABBITMQ_IMAGE", "MAILPIT_IMAGE"] :
    name => regex("(?m)^${name}=(\\S+)", file("${local.docker_directory}/.env.example"))[0]
  }

  broker_script = templatefile("${path.module}/brokers.sh.tftpl", {
    region          = local.region
    domain          = local.domain
    images          = local.broker_images
    compose         = file("${local.docker_directory}/compose.brokers.yaml")
    rabbitmq_secret = aws_secretsmanager_secret.this["brokers/rabbitmq"].name
    mail_secret     = aws_secretsmanager_secret.this["brokers/mail"].name
  })
}

module "public_ip" {
  source = "../networking/elastic-ip"

  name = "${local.prefix}-eip"
  tags = local.tags
}

module "compute" {
  source = "../compute/ec2"

  name_prefix              = local.prefix
  ami_id                   = var.settings.server.ami_id
  instance_type            = var.settings.server.instance_type
  subnet_id                = module.networking.public_subnet_id
  security_group_ids       = [module.security.security_group_id]
  iam_instance_profile     = "LabInstanceProfile"
  key_name                 = "vockey"
  root_volume_size         = var.settings.server.volume_gb
  elastic_ip_allocation_id = module.public_ip.allocation_id
  user_data                = local.broker_script
  tags                     = local.tags

  depends_on = [
    module.networking,
    terraform_data.secrets,
  ]
}

resource "aws_route53_record" "server" {
  for_each = local.broker_ports

  zone_id = aws_route53_zone.internal.zone_id
  name    = "${each.key}.${local.domain}"
  type    = "A"
  ttl     = 60
  records = [module.compute.private_ip]
}
