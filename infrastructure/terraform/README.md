# StockFlow - Infrastructure as Code

## Purpose

This directory contains the Infrastructure as Code (IaC)
implementation for StockFlow's AWS environments.

The infrastructure follows an incremental provisioning
strategy focused on reproducibility, environment isolation,
security, maintainability, and cost efficiency.

Terraform manages application infrastructure, while
PowerShell and AWS CLI manage the initial remote state
bootstrap.

## Environment Configuration

StockFlow maintains two independent AWS environments
hosted in separate AWS accounts.

| Environment | AWS CLI Profile | AWS Account ID | Region |
|---|---|---|---|
| QA | stockflow-qa | 020096734544 | us-east-1 |
| Production | stockflow-prod | 845134731814 | us-east-1 |

Each environment has independent credentials, networking,
remote state storage, and cloud resources.

Cross-environment resource provisioning is restricted
through explicit AWS account validation.

## Directory Structure

```text
infrastructure/terraform/
├── bootstrap/
│   └── Initialize-RemoteState.ps1
├── environments/
│   ├── qa/
│   │   ├── backend.hcl.example
│   │   ├── main.tf
│   │   ├── outputs.tf
│   │   ├── providers.tf
│   │   ├── static-ip.tf
│   │   ├── variables.tf
│   │   └── versions.tf
│   └── production/
│       ├── backend.hcl.example
│       ├── main.tf
│       ├── outputs.tf
│       ├── providers.tf
│       ├── static-ip.tf
│       ├── variables.tf
│       └── versions.tf
├── modules/
│   ├── compute/
│   ├── dns/
│   ├── networking/
│   │   └── elastic-ip/
│   ├── persistence/
│   └── security/
└── README.md
```

Environment directories contain independent Terraform
root configurations.

Reusable infrastructure components are organized
under the modules directory.

## Prerequisites

The following tools are required:

- Git.
- PowerShell.
- AWS CLI v2.
- Terraform 1.10 or later, below version 2.0.
- HashiCorp AWS Provider 6.x.

The Terraform dependency lock files must remain
version-controlled to ensure reproducible provider
installations.

## AWS Authentication

AWS authentication uses named CLI profiles and
temporary AWS Academy credentials.

The following profiles must be configured:

- `stockflow-qa`
- `stockflow-prod`

Credentials must remain outside the repository in
the local AWS credentials file.

Validate the AWS account before performing any
infrastructure operation.

### QA Account Validation

```powershell
aws sts get-caller-identity `
    --profile stockflow-qa `
    --query Account `
    --output text
```

Expected account:

```text
020096734544
```

### Production Account Validation

```powershell
aws sts get-caller-identity `
    --profile stockflow-prod `
    --query Account `
    --output text
```

Expected account:

```text
845134731814
```

Expired credentials must be renewed using AWS Academy.

Credential renewal does not require infrastructure
recreation or Terraform state migration.

## Remote State Bootstrap

Remote state infrastructure is initialized using
a PowerShell script and AWS CLI.

The bootstrap script is located at:

```text
bootstrap/Initialize-RemoteState.ps1
```

### Architectural Decision

The original implementation attempted to provision
the S3 state buckets directly through Terraform.

However, AWS Academy applies Service Control Policies
that explicitly deny certain S3 administrative
operations, including:

```text
s3:GetBucketObjectLockConfiguration
```

The Terraform AWS Provider attempts to read this
configuration during S3 bucket resource management,
causing provisioning failures within the restricted
AWS Academy environment.

To maintain compatibility with these restrictions,
StockFlow uses a script-based bootstrap strategy.

PowerShell and AWS CLI initialize the remote state
storage using permitted AWS operations.

Terraform remains responsible for application
infrastructure provisioning and lifecycle management.

This approach preserves infrastructure reproducibility
without requiring modifications to AWS Academy
security policies.

### Bootstrap Execution

Execute the following commands from the repository root.

For QA:

```powershell
.\infrastructure\terraform\bootstrap\Initialize-RemoteState.ps1 `
    -Environment qa
```

For Production:

```powershell
.\infrastructure\terraform\bootstrap\Initialize-RemoteState.ps1 `
    -Environment production
```

The script validates the target AWS account and
configures the corresponding S3 state bucket.

The bootstrap script should be used when initializing
or intentionally recovering remote state infrastructure.

Existing state buckets must not be deleted or recreated
during normal application infrastructure operations.

Allow sufficient time for S3 versioning propagation
after its initial activation before writing state objects.

## Remote State Storage

Each environment uses an independent Amazon S3 bucket.

| Environment | S3 Bucket |
|---|---|
| QA | stockflow-tfstate-020096734544-us-east-1 |
| Production | stockflow-tfstate-845134731814-us-east-1 |

The remote state object keys are:

### QA

```text
stockflow/qa/terraform.tfstate
```

### Production

```text
stockflow/production/terraform.tfstate
```

Remote state storage implements the following
security controls:

- Server-side encryption using SSE-S3 (AES256).
- S3 bucket versioning.
- Complete public access blocking.
- HTTPS-only transport policy.
- Explicit AWS account and bucket ownership validation.
- Independent state storage for each environment.
- Native S3 state locking.

These controls protect infrastructure state against
unauthorized public access, accidental overwrites,
insecure transport, and concurrent Terraform operations.

## Terraform State Locking

StockFlow uses native S3 state locking through:

```hcl
use_lockfile = true
```

This mechanism prevents concurrent Terraform operations
from modifying the same infrastructure state.

A separate DynamoDB locking table is not required.

Terraform state locking is independent of S3 Object Lock.

S3 Object Lock is not required for the current
StockFlow remote state implementation.

State locking must remain enabled during normal
infrastructure operations.

## Backend Configuration

Each environment contains a version-controlled
backend configuration template:

```text
backend.hcl.example
```

The local backend configuration is stored in:

```text
backend.hcl
```

The local configuration must not be committed
to the repository.

### QA Backend

```hcl
bucket              = "stockflow-tfstate-020096734544-us-east-1"
key                 = "stockflow/qa/terraform.tfstate"
region              = "us-east-1"
profile             = "stockflow-qa"
allowed_account_ids = ["020096734544"]
encrypt             = true
use_lockfile        = true
```

### Production Backend

```hcl
bucket              = "stockflow-tfstate-845134731814-us-east-1"
key                 = "stockflow/production/terraform.tfstate"
region              = "us-east-1"
profile             = "stockflow-prod"
allowed_account_ids = ["845134731814"]
encrypt             = true
use_lockfile        = true
```

Create the local backend configuration by copying
the corresponding example file.

The environment, account identifier, bucket name,
state key, and AWS profile must be verified before
Terraform initialization.

## Terraform Initialization

### QA

```powershell
Set-Location C:\GitHub\stockflow\infrastructure\terraform\environments\qa

Copy-Item .\backend.hcl.example .\backend.hcl

terraform init "-backend-config=backend.hcl"

terraform validate
```

### Production

```powershell
Set-Location C:\GitHub\stockflow\infrastructure\terraform\environments\production

Copy-Item .\backend.hcl.example .\backend.hcl

terraform init "-backend-config=backend.hcl"

terraform validate
```

If a local backend.hcl file already exists, verify
its contents instead of overwriting it.

Existing Terraform state must not be discarded
during backend reconfiguration.

## Static Public IP Addresses

StockFlow reserves an independent AWS Elastic IP
for each environment.

The addresses provide stable public entry points
for future application deployments and DNS records.

Elastic IP provisioning is managed through the
reusable Terraform module located at:

```text
modules/networking/elastic-ip/
```

The module is integrated into each environment
through the static-ip.tf configuration file.

Both Elastic IP addresses have been provisioned
before compute infrastructure deployment.

This approach allows DNS configuration to be
prepared independently of application deployment.

The addresses must remain allocated to preserve
their association with future domain records.

Elastic IP addresses are not yet associated with
EC2 instances during the initial provisioning phase.

## Network Planning

Each environment maintains an independent,
non-overlapping network address range.

| Environment | Planned VPC CIDR |
|---|---|
| QA | 10.10.0.0/16 |
| Production | 10.20.0.0/16 |

These ranges are reserved for future StockFlow
Virtual Private Cloud configurations.

Existing AWS default VPCs are not modified by
the current implementation.

## Infrastructure Provisioning Workflow

Infrastructure changes must follow a controlled
Terraform workflow.

### 1. Format

From the repository root:

```powershell
terraform "-chdir=infrastructure/terraform" fmt -recursive
```

### 2. Validate

From the corresponding environment directory:

```powershell
terraform validate
```

### 3. Generate an Execution Plan

```powershell
terraform plan "-lock-timeout=60s" "-out=infrastructure.tfplan"
```

### 4. Inspect the Execution Plan

```powershell
terraform show infrastructure.tfplan
```

Review the following before approving any changes:

- Target AWS account.
- Deployment environment.
- Resources to be created.
- Resources to be modified.
- Resources to be destroyed.
- Estimated infrastructure costs.
- Security implications.

Unexpected resource replacements or deletions
must be investigated before proceeding.

### 5. Apply the Reviewed Plan

Only after the execution plan has been reviewed
and authorized:

```powershell
terraform apply "-lock-timeout=60s" infrastructure.tfplan
```

Production infrastructure changes require the
corresponding approval process.

### 6. Verify Infrastructure State

```powershell
terraform state list

terraform output

terraform plan "-lock-timeout=60s"
```

A successful verification without configuration
drift should report:

```text
No changes. Your infrastructure matches the configuration.
```

## Infrastructure Outputs

The Terraform environments expose the following
outputs:

| Output | Description |
|---|---|
| environment | Current deployment environment |
| aws_region | Configured AWS region |
| planned_vpc_cidr | Planned network address range |
| public_ip | Allocated Elastic IP address |
| elastic_ip_allocation_id | Elastic IP allocation identifier |

Retrieve the public IPv4 address:

```powershell
terraform output -raw public_ip
```

Retrieve the allocation identifier:

```powershell
terraform output -raw elastic_ip_allocation_id
```

Terraform outputs and AWS CLI queries should be
used to retrieve authoritative infrastructure
identifiers instead of hardcoding them in
application configuration.

## Infrastructure Roadmap

Infrastructure is implemented incrementally.

| Phase | Component | Status |
|---|---|---|
| 1 | Terraform foundation | Completed |
| 2 | Remote state bootstrap | Completed |
| 3 | Independent S3 backends | Completed |
| 4 | Static public IP addresses | Completed |
| 5 | Domain configuration | Pending |
| 6 | VPC and network segmentation | Planned |
| 7 | Security Groups and access controls | Planned |
| 8 | EC2 and persistent EBS storage | Planned |
| 9 | Docker Engine and Docker Compose | Planned |
| 10 | Application deployment | Planned |
| 11 | HTTPS and infrastructure validation | Planned |

The initial deployment strategy uses Amazon EC2
and containerized application workloads managed
through Docker Compose.

Amazon EKS, ECR, managed databases, and load
balancers remain potential future infrastructure
components and are not part of the current
provisioned infrastructure.

## Cost Management

Infrastructure provisioning follows a
cost-conscious deployment strategy.

The following principles apply:

- Provision resources only when required.
- Avoid unnecessary running compute instances.
- Preserve Elastic IP addresses required for DNS.
- Monitor AWS Academy credit consumption.
- Avoid unnecessary NAT Gateways and load balancers.
- Review infrastructure costs before applying changes.

AWS public IPv4 addresses may incur charges even
when they are not associated with running instances.

AWS Academy budgets, laboratory expiration dates,
and resource retention policies must be reviewed
regularly.

## Security

The following security requirements apply to
all infrastructure operations:

- Never commit AWS access keys or secret keys.
- Never commit temporary AWS session tokens.
- Never commit Terraform state files.
- Never commit Terraform execution plan files.
- Never commit private backend configurations.
- Never commit sensitive Terraform variable values.
- Validate the AWS account before provisioning.
- Maintain independent QA and Production states.
- Keep remote state encryption enabled.
- Keep S3 public access blocked.
- Keep Terraform state locking enabled.
- Review execution plans before applying changes.
- Protect persistent infrastructure from unintended
  deletion or replacement.

AWS Academy security restrictions must be respected.

Infrastructure implementations must not attempt
to override organization-level security policies.

## Version Control and Governance

Infrastructure changes are developed in dedicated
feature branches and integrated into develop
through Pull Requests.

StockFlow follows Conventional Commits.

QA and Production promotions must follow the
established repository governance process.

Production changes require the corresponding
review and approval before deployment.

Terraform state, execution plans, local credentials,
and private configuration files must remain
outside version control.

Terraform dependency lock files and reusable
infrastructure configurations must remain
version-controlled.

## Current Status

The initial AWS infrastructure foundation has
been implemented during STF-22.

The current implementation includes:

- Independent AWS accounts for QA and Production.
- Dedicated AWS CLI profiles.
- Explicit AWS account validation.
- Script-based remote state bootstrap.
- Private and encrypted S3 state storage.
- S3 bucket versioning.
- HTTPS-only bucket policies.
- Native S3 state locking.
- Independent Terraform backends.
- A reusable Elastic IP module.
- Static public IPv4 addresses for both environments.

Networking, compute infrastructure, application
runtime configuration, and application deployment
will be implemented in subsequent phases.

The infrastructure foundation is ready to support
the next stage of StockFlow's cloud deployment.

## Networking Architecture

StockFlow provisions independent Virtual Private Clouds
for the QA and Production environments.

The networking module implements:

- A dedicated VPC with DNS resolution enabled.
- A public subnet for the application server.
- An Internet Gateway.
- A public route table.
- A route table association.

QA uses the 10.10.0.0/16 network, while Production
uses the 10.20.0.0/16 network.

Automatic public IPv4 assignment is disabled because
each environment uses a dedicated Elastic IP.

The initial topology avoids NAT Gateways and load
balancers to reduce infrastructure costs.

## Network Security

Each environment has an independent security group
managed through a reusable Terraform module.

Inbound access is restricted to HTTP (TCP 80) and
HTTPS (TCP 443).

Database ports, microservice ports, gRPC endpoints,
and administrative SSH access are not publicly exposed
by the default configuration.

AWS Systems Manager Session Manager is the preferred
administrative access mechanism, subject to the
permissions available in AWS Academy.

Outbound IPv4 connectivity is initially permitted
for package installation, container image retrieval,
and AWS service communication.

## Architecture Limitations

The initial deployment uses a single public subnet
and a single application server per environment.

This topology is intended for the initial deployment
milestone and does not provide multi-zone high
availability.

The infrastructure will evolve as additional
microservices and deployment requirements are introduced.









## Compute Infrastructure

StockFlow provisions independent EC2 application servers for the QA and Production environments using a reusable Terraform compute module.

Both environments implement the following configuration:

- Amazon Linux 2023 with x86_64 architecture.
- EC2 t3.medium instances.
- Two virtual CPUs and 4 GiB of nominal memory.
- Encrypted 30 GiB gp3 root EBS volumes.
- Existing Elastic IP associations.
- IMDSv2 enforcement.
- Standard CPU credit configuration.
- Environment-specific security groups.
- Root volume retention upon instance termination.

AMI identifiers are explicitly defined within each environment to prevent unplanned instance replacement caused by automatic machine image updates.

## Administrative Access

AWS Systems Manager Session Manager provides administrative access to the application servers.

The infrastructure uses the existing AWS Academy LabInstanceProfile. Public SSH access is disabled by default.

Administrative operations must be performed within the corresponding AWS environment.

## Container Runtime

Docker Engine and Docker Compose provide the initial container execution environment for StockFlow.

The reusable installation script is located at:

`bootstrap/Initialize-ContainerRuntime.sh`

The script implements:

- Docker Engine installation.
- Automatic Docker service startup.
- Pinned Docker Compose release installation.
- SHA-256 checksum verification.
- Application directory initialization.
- Container runtime validation.

The following versions were verified in both environments:

| Component | Version |
|---|---|
| Docker Client | 25.0.14 |
| Docker Engine | 25.0.18 |
| Docker Compose | v5.6.1 |

The installation procedure is currently executed manually through AWS Systems Manager.

## Persistent Storage

Each application server uses an encrypted EBS root volume.

Docker named volumes preserve application data across container recreation and instance restarts.

Root volume retention is configured to reduce the risk of accidental data loss during instance termination. Retained volumes must be reviewed to prevent unnecessary storage costs.

Persistent storage does not replace a dedicated backup and disaster recovery strategy.

## Infrastructure Validation

The QA and Production environments successfully completed the following validation activities:

- EC2 instance provisioning.
- Elastic IP association.
- Terraform configuration validation.
- Terraform infrastructure drift verification.
- AWS Systems Manager connectivity.
- Docker Engine installation.
- Docker Compose installation and checksum verification.
- Container execution.
- Named volume persistence.
- Instance restart recovery.
- CPU, memory, and storage availability verification.

The successful recovery tests confirm that Docker starts automatically and persistent volume data remains available after an instance restart.

## Operational Limitations

The current infrastructure uses a single EC2 application server per environment and does not provide high availability.

AWS Academy session expiration and resource restrictions may affect infrastructure availability.

The infrastructure is prepared for subsequent application deployment. The following capabilities remain outside the current implementation milestone:

- StockFlow application deployment.
- Web application hosting.
- Production authentication and authorization configuration.
- Institutional DNS configuration.
- HTTPS certificate management.
- Automated CI/CD pipelines.
- Automated backup and disaster recovery.
- Horizontal scaling and high availability.
