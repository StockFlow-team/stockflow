terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

resource "aws_eip" "public" {
  domain = "vpc"

  tags = merge(
    var.tags,
    {
      Name    = var.name
      Purpose = "Public Application Entry Point"
    }
  )

  lifecycle {
    prevent_destroy = true
  }
}
