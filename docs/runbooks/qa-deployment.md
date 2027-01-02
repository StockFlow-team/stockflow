# Deploy StockFlow to AWS QA

This runbook deploys the whole platform to the QA account, from an empty account to later changes.
The commands are for **Windows PowerShell 5.1** at the root of the repository. Run one block at a time
and read the result before the next one. A workflow can run the same scripts on Ubuntu.

| | |
| --- | --- |
| Account and region | `account_id` and `region` in [settings.json](../../infrastructure/terraform/environments/qa/settings.json) |
| AWS profile | `stockflow-qa` |
| Tools | Terraform (version in [.terraform-version](../../infrastructure/terraform/.terraform-version)), Python 3.11, GitHub CLI, AWS CLI v2 with the Session Manager plugin |
| Public address | One HTTPS address of API Gateway for the web and the APIs |

Read [the architecture](../architecture/terraform-infrastructure.md) first if you want to know what each part is for.

## Every time you open a terminal

Start the lab in AWS Academy, and copy its temporary credentials into the profile `stockflow-qa`. They
expire with the session.

```powershell
Set-Location C:\GitHub\stockflow
.\.venv\Scripts\Activate.ps1
$env:AWS_PROFILE = 'stockflow-qa'
$deploy = 'infrastructure\scripts\deploy'
$qa = 'infrastructure\terraform\environments\qa'
aws sts get-caller-identity --query Account --output text
```

Expect the account ID of `settings.json`. Every script and Terraform stop if the account is another one.

The virtual environment exists after this step, which you need only once for each computer:

```powershell
Set-Location C:\GitHub\stockflow
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r infrastructure\scripts\deploy\requirements.txt
```

## First deployment

It takes about an hour. Most of it is waiting for the databases and the services.

### 1. Check the account

```powershell
python $deploy\preflight.py --environment qa
```

Expect `The account is ready.` Solve every `FAIL`. A `WARN` means that Academy does not let the script
read that value. If the image of the server is not available, the message names the latest one: change
`ami_id` in `settings.json` now, because after the first apply it would replace the server.

### 2. Create the two buckets

```powershell
python $deploy\bootstrap.py --environment qa
```

Expect one bucket for the Terraform state and one for the web. Both are private and encrypted.

### 3. Connect Terraform to its state

```powershell
Copy-Item $qa\backend.hcl.example $qa\backend.hcl -Force
terraform "-chdir=$qa" init -reconfigure -lockfile=readonly "-backend-config=backend.hcl"
```

Expect `Terraform has been successfully initialized!` The option `-reconfigure` forgets the backend of
the previous account, if this computer used it.

### 4. Create the base

```powershell
terraform "-chdir=$qa" plan "-out=qa.tfplan"
python $deploy\plan_guard.py --environment qa $qa\qa.tfplan
```

Expect about 280 resources to create, none to change or delete, and the last line
`The plan keeps every database, secret, bucket, repository and the server.`

```powershell
terraform "-chdir=$qa" apply qa.tfplan
```

Expect 15 to 20 minutes, because of the eight databases. The services do not exist yet. Never close the
terminal or interrupt an apply. If it fails, see [After a partial apply](#after-a-partial-apply).

### 5. Publish the images

Choose the last successful run of Quality Gates on `develop`.

```powershell
git fetch origin develop
gh run list --workflow quality-gates.yml --branch develop --event push --status success --limit 3
$run = Read-Host 'Run ID'
python $deploy\publish.py images --environment qa --run $run --dry-run
```

Expect eight lines with `publish`. Then run it for real:

```powershell
python $deploy\publish.py images --environment qa --run $run
```

Expect a digest and the result of the vulnerability scan for each image, and at the end
`Digests of 8 services written to images.auto.tfvars.json`. The first time sends about 1.4 GB. GitHub keeps
the artifact for three days. If it expired, open the run on GitHub and choose *Re-run all jobs*.

The script stops on a critical vulnerability. Investigate it, and only then add `--allow-critical`.

### 6. Create the services

```powershell
terraform "-chdir=$qa" plan "-out=qa.tfplan"
python $deploy\plan_guard.py --environment qa $qa\qa.tfplan
```

Expect 24 resources to create: for each service, the initialization of its database, a task definition and
a service.

```powershell
terraform "-chdir=$qa" apply qa.tfplan
```

Expect 10 to 15 minutes. Each database prints `database ready`, and each service finishes when it is healthy.

### 7. Publish the web

```powershell
python $deploy\publish.py web --environment qa --run $run
```

Expect `uploaded index.html` as the last file.

### 8. Check everything

```powershell
$url = terraform "-chdir=$qa" output -raw web_url
python $deploy\smoke.py --url $url
$url
```

Expect eight lines with `PASS` and `The platform works from end to end.` The load balancer can need two
minutes to find the web files. Open the address in a browser and create your account.

### 9. Update the desktop and mobile applications

The API has a new address. Follow [the desktop runbook](desktop.md#change-the-address-of-qa) and
[the mobile runbook](mobile.md#change-the-address-of-qa).

## Later deployment

It changes only what was edited. Wait until the merge to `develop` has a successful Quality Gates run.

```powershell
git fetch origin develop
git switch --detach origin/develop
gh run list --workflow quality-gates.yml --branch develop --event push --status success --limit 3
$run = Read-Host 'Run ID'
python $deploy\publish.py images --environment qa --run $run
```

Expect `unchanged` for every service whose source did not change, and `publish` for the others.

```powershell
terraform "-chdir=$qa" plan "-out=qa.tfplan"
python $deploy\plan_guard.py --environment qa $qa\qa.tfplan
```

Expect one replaced task definition and one updated service for each new image. `No changes.` is a normal
result when only the web changed: skip the next block.

```powershell
terraform "-chdir=$qa" apply qa.tfplan
```

A service stops for one or two minutes while its new version starts. Publish the web last, and check:

```powershell
python $deploy\publish.py web --environment qa --run $run
python $deploy\smoke.py --url (terraform "-chdir=$qa" output -raw web_url)
```

Two details to remember:

- Tests, documentation and local scripts do not change an image. To take new system packages in the
  images without any other change, edit the revision comment at the top of
  [Dockerfile.ci](../../infrastructure/docker/Dockerfile.ci).
- `images.auto.tfvars.json` is not in Git. On another computer, run `publish.py images` before a plan. Without
  that file the plan would remove the services, and the guard warns about it.

## Pause and resume

Pause at the end of every working day.

```powershell
python $deploy\power.py pause
```

Expect about 10 minutes and every service with `0 of 0 running`. To work again:

```powershell
python $deploy\power.py resume
python $deploy\smoke.py --url (terraform "-chdir=$qa" output -raw web_url)
```

Expect about 15 minutes. `python $deploy\power.py status` shows the current state.

- Terraform ignores the number of running tasks, so a plan shows no changes for a pause. Resume before you
  apply, because AWS rejects changes to a stopped database.
- AWS starts a stopped database again after **seven days**. For a longer pause, run `pause` again each week.
- Academy stops the server at the end of a session and starts it with the next one, even if QA is paused. The
  brokers start with the server and keep their data.

## Cost

These are estimates with the public on-demand prices of us-east-1, without taxes or free tier. Check the
balance of the lab every day.

| Component | Running, per day | Paused, per day |
| --- | ---: | ---: |
| Eight Fargate tasks (0.5 vCPU, 1 GB) | $4.74 | $0.00 |
| Eight databases (db.t4g.micro) | $3.07 | $0.00 |
| Database storage (160 GB) | $0.61 | $0.61 |
| Private endpoints (six network interfaces) | $1.44 | $1.44 |
| Two private load balancers | $1.08 | $1.08 |
| Server (t3.medium) | $1.00 | $0.00 |
| Secrets (35) | $0.46 | $0.46 |
| Elastic IP | $0.12 | $0.12 |
| Server disk (30 GB) | $0.08 | $0.08 |
| DNS zone, image storage, logs and requests | $0.05 | $0.03 |
| **Total** | **about $12.70** | **about $3.80** |

A pause saves about 70 %. What remains can only be saved by deleting resources. `task` in `settings.json`
with `"cpu": 256` would save another $1.94 per day, but the services start much more slowly, and this was not
tested.

## Read the emails

QA sends no email to real people. Mailpit keeps every message on the server, without a public port.
Open a tunnel, and leave it running:

```powershell
$server = terraform "-chdir=$qa" output -raw instance_id
'{"portNumber":["8025"],"localPortNumber":["8025"]}' | Set-Content tunnel.tmp -Encoding Ascii
aws ssm start-session --target $server --document-name AWS-StartPortForwardingSession --parameters file://tunnel.tmp
```

Expect `Waiting for connections...` Then open <http://localhost:8025>. If the local stack already uses that port,
change `localPortNumber`. Press Ctrl+C to close the tunnel.

## Change the brokers

Terraform installs Kafka, RabbitMQ and Mailpit only on the first boot. A later change of
[compose.brokers.yaml](../../infrastructure/docker/compose.brokers.yaml), of the image versions in
[.env.example](../../infrastructure/docker/.env.example) or of the boot script never replaces the server.
Apply it with:

```powershell
terraform "-chdir=$qa" plan "-out=qa.tfplan"
python $deploy\plan_guard.py --environment qa $qa\qa.tfplan
terraform "-chdir=$qa" apply qa.tfplan
python $deploy\brokers.py --environment qa
```

The plan shows only a change of the output `broker_script`. Expect `The brokers are running.` The events wait in
the databases while a broker restarts.

## Roll back

Use the run of the release that worked. Its images are still in ECR, so nothing is uploaded and the age of
the run does not matter.

```powershell
gh run list --workflow quality-gates.yml --branch develop --event push --status success --limit 20
$run = Read-Host 'Run ID of the release that worked'
python $deploy\publish.py images --environment qa --run $run
terraform "-chdir=$qa" plan "-out=qa.tfplan"
python $deploy\plan_guard.py --environment qa $qa\qa.tfplan
terraform "-chdir=$qa" apply qa.tfplan
```

Expect `unchanged` for all eight services, and a plan that updates only the services that differ. The web can go
back with `publish.py web` only while its artifact exists, which is 14 days. A rollback does not undo a database
migration. Check first that the earlier version works with the current tables.

ECS also goes back by itself when a new version never becomes healthy. The plan then shows the service as
different again. Solve the problem before you apply.

## After a partial apply

An apply can stop because the session expired or AWS rejected something. What it created is in the state.

1. Read the first error, not the last one.
2. Renew the credentials of the profile if they expired.
3. Make a **new** plan. A saved plan is useless after a partial apply.
4. Run the guard and apply again.

| Message | What to do |
| --- | --- |
| `Error acquiring the state lock` | Make sure that no other apply is running. Then run `terraform "-chdir=$qa" force-unlock LOCK_ID` with the ID of the message. |
| `FAILED: catalog: the database roles could not be created` | The next apply runs only that initialization again. It is safe to repeat. |
| `FAILED: ... a migration, a privilege or the readiness check failed` | Look at the last change of the migrations and the image of that service. The task keeps no log, because it handles the owner password. |
| `FAILED: ... the task never started` | The message names the secret or the image that it could not read. Wait two minutes and apply again. |
| A service never becomes healthy | `aws logs tail /stockflow/qa/product-catalog --since 15m` shows its log. |
| A guard failure | Do not apply. Find out which change replaces that resource. |

Every version of the state is in the bucket. Restoring one is an exception: see
[Terraform operations](terraform-operations.md#recover-the-state).

## Known limits

- One zone holds everything. If it fails, QA stops.
- The traffic to Kafka and RabbitMQ is not encrypted. Only the services that use them can reach their ports,
  inside the private network.
- The load balancer does not verify the certificates of the services. AWS does not offer that option.
- The certificates of the services and of Mailpit last two years. To renew one, save a new value in its secret
  and start the service again. For Catalog, also start Inventory and Expiration.
- The limits of requests are for the whole API, not for each person.
- QA has no metrics: Prometheus and Grafana are [only local](observability.md).
