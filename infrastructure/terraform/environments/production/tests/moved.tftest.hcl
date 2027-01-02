# The first step builds the state that production has today. The second one plans the new code on it.
mock_provider "aws" {
  mock_resource "aws_db_instance" {
    defaults = {
      master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:us-east-1:123456789012:secret:rds!db-example" }]
    }
  }
  mock_resource "aws_vpc_endpoint" {
    defaults = { network_interface_ids = ["eni-1", "eni-2"] }
  }
  mock_data "aws_network_interface" {
    defaults = { private_ip = "10.10.10.5" }
  }
}

run "before_platform" {
  state_key = "production"

  module {
    source = "./tests/before-platform"
  }
}

run "keep_the_server" {
  command   = plan
  state_key = "production"

  variables {
    python = ["python", "-c", "pass"]
  }

  assert {
    condition     = output.instance_id == run.before_platform.instance_id && output.public_ip == run.before_platform.public_ip
    error_message = "The server and the Elastic IP of production must keep their identity."
  }
}
