# StockFlow - Infrastructure as Code

Start with the [architecture and environment inventory](../../docs/architecture/terraform-infrastructure.md),
[change policy](../../docs/governance/infrastructure-change-policy.md) and
[operations runbook](../../docs/runbooks/terraform-operations.md).
[ADR-005](../../docs/adr/ADR-005-terraform-modular-infrastructure.md) records
the proposed ownership boundaries and trade-offs.

## Layout

- `environments/qa` and `environments/production` are independent roots.
  Keep their directory names, backend keys and profile allowlists intact.
- `modules/networking/vpc`, `modules/networking/elastic-ip`,
  `modules/security/web-server` and `modules/compute/ec2` serve both roots.
- `modules/container-registry` manages private repository configuration.
  QA adopted both existing STF-30 repositories through declarative imports.
  Production contains no ECR changes.
- `bootstrap/Initialize-RemoteState.ps1` provisions state storage separately
  because AWS Academy has restricted S3 Object Lock configuration reads.
  Running it requires authorization. Native S3 locking is already configured.
- `bootstrap/Initialize-ContainerRuntime.sh` is a separate runtime operation.

## Toolchain and quality

Use the CLI version in [.terraform-version](.terraform-version) and the
committed provider locks in both roots. Keep private backend files, backups,
plans and state outside Git. Validate with an isolated data directory before
accessing QA. The [Terraform workflow](../../.github/workflows/terraform-quality.yml)
does not access either backend. Application releases have independent controls.

## Output compatibility

Both roots retain `environment`, `aws_region`, `planned_vpc_cidr`, `vpc_id`,
`public_subnet_id`, `internet_gateway_id`, `public_route_table_id`,
`availability_zone`, `web_security_group_id`, `instance_id`, `instance_type`,
`private_ip`, `ami_id`, `root_volume_id`, `public_ip`, `elastic_ip_allocation_id`
and `elastic_ip_association_id`. Use `public_ip` for the Elastic IP.

QA also exposes `public_subnet_ids`, `security_group_ids`,
`ecr_repository_names`, `ecr_repository_urls` and `ecr_repository_arns`.
The ECR maps use full repository names as keys. The QA ECS foundation provides
private application and database subnets. When web access is enabled, use
`web_url` and `web_bucket` with the [QA web runbook](../../docs/runbooks/qa-public-web.md)
for publication, demo authentication, bucket ownership and TLS boundaries.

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

## Historical validation

STF-22 recorded EC2 provisioning, runtime installation, SSM connectivity,
named volume persistence and restart recovery in both environments.
See the [technical baseline](../../docs/architecture/technical-baseline-2026-12-07.md)
for the later assessment. These are historical results. STF-31 did not
restart instances or test workloads. Production was validated offline only.
