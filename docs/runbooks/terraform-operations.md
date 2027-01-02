# Terraform operations

To deploy QA, follow [Deploy StockFlow to AWS QA](qa-deployment.md). This page covers what that runbook does
not: the offline checks, the state, a new service and the promotion to Production. The commands are for
Windows PowerShell 5.1 at the root of the repository.

## Check a change without AWS

```powershell
terraform -chdir=infrastructure/terraform fmt -check -recursive
python tests\terraform\test_plans.py
python -m unittest discover -s tests\deploy
python tests\deploy\check_databases.py
```

| Check | What it proves |
| --- | --- |
| `test_plans.py` | Both environments are valid. An empty account, the eight services, one new digest, the moves of Production, the names and the closed ports. |
| `tests\deploy` | The image hash, the publication, the initialization and the plan guard, with simulated AWS and GitHub. |
| `check_databases.py` | The SQL of the eight databases, twice, on PostgreSQL 17. It needs Docker. |

They use their own Terraform data directory and never read a backend or a credential. The first run
downloads the AWS provider. The [Terraform workflow](../../.github/workflows/terraform-quality.yml) runs the same checks.

## Add a service

1. Add its entry to `services` in
   [services.tf](../../infrastructure/terraform/modules/platform/services.tf). The comment above the map explains
   each field. The port must be the one of its `application.yml`.
2. Add its stage to [Dockerfile.ci](../../infrastructure/docker/Dockerfile.ci), with a start script named after the
   short name of the service.
3. Add it to the service lists of the Quality Gates workflow, and change the count of 8 in its export step.
4. Update the counts in the tests.

The next apply creates its repository, database and secrets, and the one after the publication starts it. No
other service changes.

## Recover the state

The state bucket keeps every version, so each one is a backup. Use this only if the state is damaged, never to
undo a change of the infrastructure. Nobody else may run Terraform at that time.

```powershell
$env:AWS_PROFILE = 'stockflow-qa'
$qa = 'infrastructure\terraform\environments\qa'
$config = Get-Content $qa\settings.json -Raw | ConvertFrom-Json
$bucket = "stockflow-tfstate-$($config.account_id)-us-east-1"
$key = 'stockflow/qa/terraform.tfstate'
aws s3api list-object-versions --bucket $bucket --prefix $key --max-items 10 --query 'Versions[].[VersionId,LastModified,Size]' --output table
$version = Read-Host 'Version to inspect'
aws s3api get-object --bucket $bucket --key $key --version-id $version $qa\recovered.tfstate
terraform "-chdir=$qa" show recovered.tfstate
```

The file holds private data of the infrastructure, although no secret values. Git ignores it. Compare it with AWS,
agree on the restoration with the team, and only then run
`terraform "-chdir=$qa" state push recovered.tfstate`. Delete the file afterwards.
This does not restore databases, images or emails.

## Promote to Production

Nothing of the platform runs in Production yet. Its account already has a network, an Elastic IP and a server,
and the code keeps them: `moved.tf` only changes their address in the state. A promotion needs the
[production approval](../governance/production-approval-policy.md) first.

The steps are those of the QA runbook with these differences:

- Use the profile `stockflow-prod`, `--environment production` and the directory `environments/production`.
- The first plan must show `12 resources only change their address in the state`, and no change or deletion of them.
- Production never takes an image from GitHub. It copies the same digests from QA, without building them again:

```powershell
$env:AWS_PROFILE = 'stockflow-prod'
$run = Read-Host 'Run ID that QA already runs'
python infrastructure\scripts\deploy\publish.py images --environment production --run $run --source-profile stockflow-qa --dry-run
```

- The server exists, so its first boot has passed. Run `brokers.py --environment production` between the two applies.
- `power.py` works only on QA.

Decide these points before the first promotion:

- The services have only one secure profile, `qa`, so Production would use it too. Its tokens name the issuer
  `stockflow-qa`. The two environments still have different signing keys.
- Emails would stay in Mailpit. Real emails need an approved SMTP server.
- Ports 80 and 443 of the server are still open there, as before, and nothing uses them. Set `public_web_ports` to
  `false` to close them.
