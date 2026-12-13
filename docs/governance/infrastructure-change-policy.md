# Infrastructure change policy

## Ownership and access

Use one approved account, named profile, provider allowlist, versioned S3
bucket and key per environment. Verify identity and bucket ownership before
access. Reject environment overrides and unexpected workspaces. Production
requires the [Production approval process](production-approval-policy.md)
and separate authorization even for remote discovery during QA work.

Keep credentials, state, plans, backups and generated backend metadata private.
Keep dependency locks under version control. Bootstrap, permission changes,
state migrations and recovery interventions require separate reviews.
Preserve existing encryption and retention controls. Never exchange active
state between accounts or use the state bucket for application artifacts.

## Review and approval

1. Record the revision, uncommitted configuration hashes, CLI and provider
   versions, workspace, backend, state lineage, serial and version ID.
   Inventory live identifiers and ownership. Stop on conflicting ownership.
2. Take a private backup and test recovery. Separate backend, version, address
   and physical changes. Keep addresses stable or document exact moves.
3. Save a locked plan using normal refresh. Review drift independently of the
   detailed exit code. Record resource actions, move pairs, import addresses
   and IDs, output changes, cost, security impact and recovery options.
4. For preservation work require zero resource creations, updates, deletions
   and replacements. Match only reviewed moves, imports and new outputs.
   Review any observed drift against AWS and the saved state before accepting
   an exact fingerprint. Unexpected differences stop the operation.
5. Obtain explicit approval for the exact SHA-256, environment and operation.
   A saved plan can execute without another prompt. Any change in inputs,
   state, credentials context or source invalidates the review.
6. Verify identifiers, state history, locking, repository settings and every
   image digest after execution. Require a new no-change QA plan. If a write
   fails, preserve evidence and investigate the latest version before recovery.

## Separate lifecycles

The Terraform workflow checks formatting, provider locks, configuration and
offline tests. Application quality gates remain independent. Neither workflow
authorizes an infrastructure change. Repository adoption gives Terraform
responsibility for ECR settings. Image publishing, deployment, database
backups and vulnerability review follow their own approval procedures.
