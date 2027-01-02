# ADR-005: Terraform ownership and remote state

| Property | Value |
|---|---|
| Status | Replaced by [ADR-008](ADR-008-one-platform-definition.md), except for the separate accounts, states and bootstrap |
| Related issue | STF-31 |
| Scope | Infrastructure ownership and recovery |

## Context

STF-22 provisioned EC2, networking and security through four reusable modules.
STF-30 published immutable artifacts in two private QA repositories. The repositories
already have consumers and tags. The release process verifies images by digest.
AWS Academy has previously denied S3 Object Lock configuration reads during
bucket provisioning. Backend bootstrap therefore runs separately from Terraform.

## Decision

Keep a root per account, the four existing module calls and the original S3 keys.
Use a single reviewed Terraform CLI release with locked AWS provider packages.
Keep the existing profile and account allowlist on both sides of each root.
Use native S3 lock files and versioned backups. Verify recovery in private storage.

Manage repository configuration in a separate module keyed by full ECR name.
Adopt existing repositories through reviewed declarative imports. Preserve the
original resource tags, including their case, even where provider defaults differ.
Leave image publication, retention decisions and workload releases outside Terraform.

## Alternatives and trade-offs

- A single root with workspaces would share more configuration but would require
  additional safeguards against using credentials for the wrong account.
- Moving the four existing modules into a new hierarchy would add address changes
  without changing resource ownership. Retaining addresses avoids that migration.
- Managing the state bucket from the application root would couple its availability
  to the stack it protects and to restricted S3 APIs. Separate bootstrap requires
  independent reviews of bucket policy and version history.
- Creating replacement repositories could disconnect existing releases from their
  digests. Import keeps the repository identity and requires inventory before adoption.

## Consequences and follow-up

The small roots duplicate some wiring. Review provider locks together. Test the
preservation control independently of application builds. Audit access when Academy
sessions change and require independent evidence for Production. No additional
network capacity or paid services are required for this decision.

One public subnet in one zone limits availability. Revisit private networking,
cost, academic requirements and AWS Academy permissions before selecting an
orchestrator. This decision does not select ECS or EKS.
