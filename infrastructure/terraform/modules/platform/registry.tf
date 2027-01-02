resource "aws_ecr_repository" "service" {
  for_each = var.services

  name                 = "stockflow/${each.value.name}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false
  tags                 = local.service_tags[each.key]

  encryption_configuration {
    encryption_type = "AES256"
  }

  image_scanning_configuration {
    scan_on_push = true
  }

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_ecr_lifecycle_policy" "service" {
  for_each = var.services

  repository = aws_ecr_repository.service[each.key].name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep every release and expire untagged uploads after 30 days"
      selection    = { tagStatus = "untagged", countType = "sinceImagePushed", countUnit = "days", countNumber = 30 }
      action       = { type = "expire" }
    }]
  })
}
