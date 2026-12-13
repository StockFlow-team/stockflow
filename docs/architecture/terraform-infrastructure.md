# Terraform infrastructure

## Environment boundaries

Each root in `infrastructure/terraform/environments` owns one account in
`us-east-1`. The directory basename selects the profile, account and VPC CIDR.
Keep the root directory names unchanged. Use the default workspace only.

| Root | Profile / allowed account | S3 bucket | Key |
|---|---|---|---|
| qa | stockflow-qa / 020096734544 | stockflow-tfstate-020096734544-us-east-1 | stockflow/qa/terraform.tfstate |
| production | stockflow-prod / 845134731814 | stockflow-tfstate-845134731814-us-east-1 | stockflow/production/terraform.tfstate |

Both the provider and the S3 backend restrict account IDs. The private
`backend.hcl` must agree with the reviewed example in its root. The default
workspace uses the exact key above. A different workspace changes the key.
The Production identifiers describe local configuration. STF-31 only inspected
QA remotely. Production requires its own authorization and verification.

## Ownership and dependencies

| Module call | Source under `modules/` | Responsibility |
|---|---|---|
| networking | networking/vpc | VPC, subnet, internet gateway, route table and association |
| public_ip | networking/elastic-ip | Static allocation with deletion protection |
| security | security/web-server | Web security group, two ingress rules and one egress rule in the VPC |
| compute | compute/ec2 | EC2, encrypted root disk settings and association with the existing allocation |
| container_registry | container-registry | Two existing private ECR repositories managed in QA |

Existing module addresses remain stable. The root disk is part of the instance
configuration. The primary network interface follows EC2. The AMI, `vockey`
and `LabInstanceProfile` are external inputs. The default VPC, default security
group, main route table, state storage and web release bucket stay outside
these resources. The DNS and persistence directories are placeholders.

## Observed QA network

The following relationships were verified in QA during STF-31. An internet
route makes the subnet public even with automatic public IPv4 assignment off.
The instance uses an Elastic IP. The diagram shows route and attachment
relationships. It does not assert that an application health check passed.

```mermaid
flowchart LR
    subgraph vpc["QA VPC 10.10.0.0/16"]
        subgraph az["us-east-1f"]
            subnet["Public subnet 10.10.1.0/24"] --> server["EC2 t3.medium"]
            sg["Web security group"] --> server
            server --> disk["Encrypted gp3 30 GiB"]
        end
        subnet --> table["Explicit route table"]
        table -->|"0.0.0.0/0"| igw["Internet Gateway"]
    end
    ip["Elastic IP"] --> server
```

| Property | QA observation | Production configuration only |
|---|---|---|
| VPC / subnet | 10.10.0.0/16, 10.10.1.0/24 | 10.20.0.0/16, 10.20.1.0/24 |
| AZ | us-east-1f | Assigned on creation, unverified |
| Route table | rtb-04dd5de29e172aac5 via rtbassoc-0117224e45662c485 | Dedicated public table and explicit association |
| Gateway | igw-04ac572d2637dc580, active default route | Direct default route configured |
| Public IPv4 assignment | Disabled on launch, allocation associated separately | Same configuration |
| Private subnets | None in this VPC | None declared |

The main QA route table only carries the local route. No NAT gateways or VPC
endpoints were observed in this VPC. The web security group admits TCP 80 and
443 from IPv4 and allows outbound IPv4. One host and one zone provide no
multi-zone failover. Private subnets and egress design require a separate
availability, permissions and cost review before selecting an orchestrator.

## State and release boundaries

The separate [bootstrap script](../../infrastructure/terraform/bootstrap/Initialize-RemoteState.ps1)
owns initial bucket setup. Running it can change AWS resources. The application
roots never manage their own buckets. QA has bucket-owner enforcement, AES256,
all four public access blocks, an HTTPS-only policy and versioning. No lifecycle
expiry rule was observed. Native S3 locks use a temporary `.tflock` object.
Version history records its acquisition and deletion. S3 Object Lock is a
different retention mechanism. See the [S3 backend reference](https://developer.hashicorp.com/terraform/language/backend/s3).

QA retains the declarative imports keyed by the two existing repository names.
Both addresses are present in state. The module
requires immutable tags, AES256 and scan on push. The original resource tags
override all three provider defaults. Keep the provider defaults unchanged for
other modules. A missing tag or a different encryption setting requires a
fresh review. `prevent_destroy` works while its configuration remains present.
`force_delete = false` protects nonempty repositories during provider deletion.
Neither protects images from API operations outside Terraform. The module
defines no repository policies, registry rules, image expiration or publication.

### QA adoption verification

On 2026-12-11 (America/Guayaquil), QA adopted `stockflow/product-catalog`
and `stockflow/inventory-management`. The approved plan imported both without
creating, updating or deleting physical resources. The state lineage continued
from serial 3 to 4. All 12 previous IDs, 17 previous outputs and six image
digests matched. The five new outputs matched the approved plan.

The next locked plan reported 14 managed instances, 22 outputs, zero actions
and no drift. A separate recovery copy matched the new backup by SHA-256.
The QA gateway redirected HTTP to HTTPS, served the root page with 200 and
returned the expected 401 for anonymous catalog and inventory requests.
These checks cover reachability and authentication boundaries only.

The [release process](container-artifact-management.md) owns artifact integrity
and digest selection. Image scans still require independent security review.
Terraform plans never redeploy Docker Compose, rotate application data or
rebuild images. Use the [runbook](../runbooks/terraform-operations.md) and
[change policy](../governance/infrastructure-change-policy.md) for state operations.
