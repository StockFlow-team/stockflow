# Academy denies the bucket resource's Object Lock read. On the recovery
# apply only, forget the tainted binding and keep the physical bucket.
removed {
  from = aws_s3_bucket.web
  lifecycle {
    destroy = false
  }
}

variable "web_bucket_name" {
  description = "Existing QA frontend bucket. Verify owner, encryption and public access block via CLI before use."
  type        = string
  default     = null

  validation {
    condition     = !var.web_enabled || var.web_bucket_name == "stockflow-qa-web-b28d3122d5824b5837f3c1b043"
    error_message = "Public web access requires the verified QA frontend bucket."
  }
}

resource "aws_s3_bucket_public_access_block" "web" {
  count                   = var.web_enabled ? 1 : 0
  bucket                  = var.web_bucket_name
  block_public_acls       = true
  ignore_public_acls      = true
  block_public_policy     = true
  restrict_public_buckets = true

  lifecycle {
    prevent_destroy = true
  }
}

locals {
  web_bucket_arn   = var.web_enabled ? "arn:aws:s3:::${var.web_bucket_name}" : null
  web_static_paths = ["/index.html", "/assets/*", "/favicon.svg", "/icons.svg"]
  web_objects      = var.web_enabled ? [for path in local.web_static_paths : "${local.web_bucket_arn}${path}"] : []
}

# The ALB needs IP targets. Keep S3 DNS and the gateway used for ECR layers
# unchanged. This endpoint accepts only reads of the published web objects.
resource "aws_vpc_endpoint" "web" {
  count               = var.web_enabled ? 1 : 0
  vpc_id              = module.networking.vpc_id
  service_name        = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type   = "Interface"
  private_dns_enabled = false
  subnet_ids          = local.web_subnets
  security_group_ids  = [aws_security_group.web["s3"].id]
  tags                = merge(local.web_tags, { Name = "${local.web_name}-s3" })

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = "*"
      Action    = "s3:GetObject"
      Resource  = local.web_objects
    }]
  })
}

resource "aws_s3_bucket_policy" "web" {
  count  = var.web_enabled ? 1 : 0
  bucket = var.web_bucket_name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "ReadThroughWebEndpoint"
        Effect    = "Allow"
        Principal = "*"
        Action    = "s3:GetObject"
        Resource  = local.web_objects
        Condition = { StringEquals = { "aws:SourceVpce" = aws_vpc_endpoint.web[0].id } }
      },
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [local.web_bucket_arn, "${local.web_bucket_arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      }
    ]
  })

  depends_on = [aws_s3_bucket_public_access_block.web]
}

resource "aws_lb_target_group" "web_static" {
  count       = var.web_enabled ? 1 : 0
  name        = "${local.web_name}-static"
  target_type = "ip"
  vpc_id      = module.networking.vpc_id
  port        = 443
  protocol    = "HTTPS"
  tags        = local.web_tags

  # Health checks send an IP Host header. Use the us-east-1 path-style
  # object URL. This target becomes healthy after the index is uploaded.
  health_check {
    protocol          = "HTTPS"
    path              = "/${var.web_bucket_name}/index.html"
    matcher           = "200"
    healthy_threshold = 2
  }
}

# The endpoint creates one interface per subnet. Use a known count at plan time.
data "aws_network_interface" "web_static" {
  count = length(local.web_subnets)
  id    = sort(aws_vpc_endpoint.web[0].network_interface_ids)[count.index]
}

resource "aws_lb_target_group_attachment" "web_static" {
  count            = length(local.web_subnets)
  target_group_arn = aws_lb_target_group.web_static[0].arn
  target_id        = data.aws_network_interface.web_static[count.index].private_ip
}

resource "aws_lb_listener_rule" "web_static" {
  count        = var.web_enabled ? 1 : 0
  listener_arn = aws_lb_listener.web[0].arn
  priority     = 30
  tags         = local.web_tags

  condition {
    path_pattern {
      regex_values = ["^/(index[.]html|favicon[.]svg|icons[.]svg|assets/.+)$"]
    }
  }

  condition {
    http_request_method {
      values = ["GET"]
    }
  }

  transform {
    type = "host-header-rewrite"
    host_header_rewrite_config {
      rewrite {
        regex   = "^.+$"
        replace = "${var.web_bucket_name}.s3.${var.aws_region}.amazonaws.com"
      }
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web_static[0].arn
  }

  depends_on = [aws_s3_bucket_policy.web, aws_lb_target_group_attachment.web_static]
}
