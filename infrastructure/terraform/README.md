
# StockFlow - Infrastructure as Code

## Purpose

Terraform defines the foundation for future AWS
infrastructure provisioning.

## Environment Structure

- `bootstrap/`: Remote state infrastructure.
- `environments/qa/`: Quality assurance configuration.
- `environments/production/`: Production configuration.
- `modules/`: Reusable infrastructure modules.

## Planned AWS Components

- Virtual Private Cloud and network segmentation.
- Amazon EKS and ECR.
- Service-owned persistence resources.
- IAM and security configurations.
- Route 53 DNS records.
- AWS Certificate Manager and load balancers.
- Amazon S3 remote state storage.

## State Management

QA and production must maintain independent
Terraform state files.

Remote state will use an encrypted and versioned
S3 bucket with state locking and controlled access.

## Initial Validation

Execute the following commands from the
repository root.

    terraform -chdir=infrastructure/terraform fmt -recursive

    terraform -chdir=infrastructure/terraform/environments/qa init -backend=false
    terraform -chdir=infrastructure/terraform/environments/qa validate

    terraform -chdir=infrastructure/terraform/environments/production init -backend=false
    terraform -chdir=infrastructure/terraform/environments/production validate

## Security

Never commit AWS credentials, Terraform state,
private backend configuration, or sensitive
variable values.

## Current Status

The Terraform foundation is prepared for future
AWS provisioning.

No cloud resources are provisioned during STF-16.
