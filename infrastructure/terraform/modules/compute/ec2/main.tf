terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

resource "aws_instance" "this" {
  ami           = var.ami_id
  instance_type = var.instance_type

  subnet_id              = var.subnet_id
  vpc_security_group_ids = var.security_group_ids

  iam_instance_profile = var.iam_instance_profile
  key_name             = var.key_name

  associate_public_ip_address = false

  # It runs on the first boot only. A later version is applied through Systems Manager,
  # so an edit here never stops or replaces the instance.
  user_data = var.user_data

  lifecycle {
    prevent_destroy = true

    ignore_changes = [
      associate_public_ip_address,
      user_data
    ]
  }

  monitoring    = false
  ebs_optimized = true

  credit_specification {
    cpu_credits = "standard"
  }

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_size           = var.root_volume_size
    volume_type           = "gp3"
    encrypted             = true
    delete_on_termination = false

    tags = merge(var.tags, {
      Name    = "${var.name_prefix}-root-volume"
      Purpose = "Operating System and Persistent Storage"
    })
  }

  tags = merge(var.tags, {
    Name    = "${var.name_prefix}-server"
    Purpose = "StockFlow Application Server"
  })
}

resource "aws_eip_association" "this" {
  instance_id   = aws_instance.this.id
  allocation_id = var.elastic_ip_allocation_id

  allow_reassociation = false
}
