# Terraform operations

Use Windows PowerShell 5.1 at the repository root for QA. Run each block
separately and stop on errors. This procedure assumes an existing QA backend.
For Production only use the offline checks until a separate review is authorized.

## Offline checks

```powershell
$ErrorActionPreference = 'Stop'
$tf = (Resolve-Path 'infrastructure/terraform').Path
$qa = Join-Path $tf 'environments/qa'
$scripts = (Resolve-Path 'infrastructure/scripts/terraform').Path
$pin = (Get-Content "$tf/.terraform-version" -Raw).Trim()
$cli = terraform version -json | ConvertFrom-Json
if ($LASTEXITCODE -or $cli.terraform_version -cne $pin) { throw 'Check CLI version' }
git status --short --branch
git rev-parse HEAD
aws --version
$PSVersionTable.PSVersion
terraform "-chdir=$tf" fmt -check -recursive
if ($LASTEXITCODE) { throw 'Format check failed' }
if ($env:TF_DATA_DIR) { throw 'Start in a clean shell' }
try {
    foreach ($name in 'qa','production') {
        $dir = Join-Path $tf "environments/$name"
        $env:TF_DATA_DIR = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
        terraform "-chdir=$dir" init -backend=false -input=false -lockfile=readonly
        if ($LASTEXITCODE) { throw 'Check provider installation' }
        terraform "-chdir=$dir" validate
        if ($LASTEXITCODE) { throw 'Root validation failed' }
    }
} finally { $env:TF_DATA_DIR = $null }
& ./tests/terraform/Test-PreservationPlan.Tests.ps1
if ($LASTEXITCODE) { throw 'Preservation tests failed' }
```

Offline validation disables the backend. It can download providers from the
registry. For an installed, trusted mirror append `"-plugin-dir=$dir/.terraform/providers"`
to init. Review dependency checksums for Windows and Linux. The independent
[workflow](../../.github/workflows/terraform-quality.yml) also runs the ECR
contract with a mock provider and a temporary copy of the QA lock file.

## QA identity and backend

Use fresh Academy credentials. Verify identity before every remote phase.
The configuration selects QA through the root directory name. Inspect the
[expected boundary](../architecture/terraform-infrastructure.md) and the
reviewed backend example. Never print credential files or backend metadata.

```powershell
$account = '020096734544'
$bucket = "stockflow-tfstate-$account-us-east-1"
$key = 'stockflow/qa/terraform.tfstate'
$flags = @('--profile','stockflow-qa','--region','us-east-1','--no-cli-pager')
$owner = @('--bucket',$bucket,'--expected-bucket-owner',$account)
function Confirm-StockFlowQa {
    if (Get-ChildItem Env: | Where-Object Name -Match '^(AWS_|TF_)') {
        throw 'Review environment overrides first'
    }
    $id = aws sts get-caller-identity @flags --query Account --output text
    if ($LASTEXITCODE -or $id -cne $account) { throw 'Wrong or expired identity' }
}
Confirm-StockFlowQa
foreach ($operation in 'get-bucket-versioning','get-bucket-encryption',
          'get-public-access-block','get-bucket-policy-status','get-bucket-ownership-controls') {
    aws s3api $operation @owner @flags
    if ($LASTEXITCODE) { throw "Review $operation" }
}
aws s3api head-object @owner @flags --key $key --query '[VersionId,ServerSideEncryption]'
if ($LASTEXITCODE) { throw 'State unavailable' }
```

Verify versioning, ownership, HTTPS-only denial, encryption, all public
access blocks and retention rules. Stop if the key is missing, an unexpected
state exists or the profile cannot access it. The separate bootstrap script
writes to AWS and requires explicit authorization. Never rerun it to fix
credentials. Academy has restricted reads of S3 Object Lock configuration.

On a **fresh checkout** prepare a local `backend.hcl` from the reviewed QA
example only if absent. For an initialized checkout, inspect the existing
backend first. Stop on a mismatch or any request to migrate or reconfigure.
A routine init loads new modules for the same verified backend.

```powershell
Confirm-StockFlowQa
if (!(Test-Path -LiteralPath "$qa/backend.hcl")) {
    [IO.File]::Copy("$qa/backend.hcl.example", "$qa/backend.hcl")
}
if ((Get-FileHash "$qa/backend.hcl").Hash -cne (Get-FileHash "$qa/backend.hcl.example").Hash) {
    throw 'Review backend difference'
}
terraform "-chdir=$qa" init "-backend-config=backend.hcl" -input=false -lockfile=readonly
if ($LASTEXITCODE) { throw 'Stop and review initialization' }
$ws = terraform "-chdir=$qa" workspace show
if ($LASTEXITCODE -or $ws -cne 'default') { throw 'Unexpected workspace' }
terraform "-chdir=$qa" state list
if ($LASTEXITCODE) { throw 'Review access or backend' }
```

## Inventory, backup and recovery test

Compare the addresses with live IDs and check for other owners before imports.
Preserve untagged manifests and the registry index. Compare ARNs, URLs, tags,
mutability, encryption, scan settings, repository policies and lifecycle rules.
A missing policy is distinct from access denied.

```powershell
Confirm-StockFlowQa
$names = @('stockflow/product-catalog','stockflow/inventory-management')
aws ecr describe-repositories @flags --repository-names @names
if ($LASTEXITCODE) { throw 'Repository inventory failed' }
foreach ($repo in $names) {
    $arn = "arn:aws:ecr:us-east-1:$account" + ":repository/$repo"
    aws ecr list-tags-for-resource @flags --resource-arn $arn
    if ($LASTEXITCODE) { throw 'Tag inventory failed' }
    aws ecr describe-images @flags --repository-name $repo --query 'imageDetails[].[imageTags,imageDigest]'
    if ($LASTEXITCODE) { throw 'Image inventory failed' }
}
$snapshot = & "$scripts/Save-QaStateBackup.ps1"
$snapshot
if ((Get-FileHash $snapshot.verifiedRecovery).Hash -cne $snapshot.sha256) {
    throw 'Recovered checksum mismatch'
}
```

The backup tool downloads an exact S3 version into a new user-only directory
under `$HOME/StockFlow-infrastructure-evidence/STF-31/backups`. A separate
`recovery` copy is read as strict UTF-8 and checked against the original for
state structure, lineage, serial, Terraform version, managed instances and
SHA-256. Confirm the version ID is still current. Keep the metadata file.
A real restore needs an incident owner, a write freeze, a backup of the latest
state, independent version selection, a comparison with AWS and explicit
authorization. Rehearse into a private directory first. State recovery cannot
recover PostgreSQL, n8n, EBS contents or registry images.

## Locked planning and review

Use an access-restricted directory outside Git. The STF-31 evidence directory
was provisioned separately. Record the revision, working changes and hashes of
all Terraform inputs. Never overwrite a reviewed plan.

```powershell
Confirm-StockFlowQa
$plans = Join-Path $HOME 'StockFlow-infrastructure-evidence/STF-31/plans'
if (!(Test-Path $plans -PathType Container)) { throw 'Prepare private plan directory first' }
Get-Acl -LiteralPath $plans | Format-List AccessToString
$plan = Join-Path $plans ("qa-" + [guid]::NewGuid() + ".tfplan")
terraform "-chdir=$qa" plan -input=false -detailed-exitcode "-lock-timeout=60s" "-out=$plan"
$code = $LASTEXITCODE
if ($code -notin 0,2) { throw 'Plan failed' }
Get-FileHash -LiteralPath $plan
aws s3api list-object-versions @owner @flags --prefix "$key.tflock" --max-items 6
```

Exit 0 means no proposed changes, 2 means review changes and 1 means error.
Confirm a lock version followed by its delete marker for the operation.
Review the saved plan privately from the same initialized root. Never put JSON
in a report or a CI log. An exit code of 0 can still include observed drift.

```powershell
Push-Location $qa
try {
    & "$scripts/Test-PreservationPlan.ps1" -PlanPath $plan
    $reviewCode = $LASTEXITCODE
} finally { Pop-Location }
if ($reviewCode) { throw 'Investigate drift and compare the reviewed mapping' }
```

The strict check expects no changes. It rejects malformed or incomplete
plans, drift, unexpected moves, imports, output changes and managed mutations.

### QA after the STF-31 import

The first QA adoption was completed. Plan `03-ecr.tfplan` has already run.
Never reuse it. Both repositories are now in state under the following addresses.

- `module.container_registry.aws_ecr_repository.this["stockflow/product-catalog"]`
- `module.container_registry.aws_ecr_repository.this["stockflow/inventory-management"]`

Keep the declarative import block. Normal plans should expect zero imports,
zero moves and zero output changes. The post-apply plan passed the strict
check without a drift fingerprint. Stop if a previously managed repository
appears as a new import or a creation. Investigate the backend, workspace
and state history before considering another change.

For a future adoption use independently reviewed `-ExpectedImports` address-to-ID
pairs and `-ExpectedNewOutputs` names. Use `-ExpectedMoves` with source-to-destination
pairs only for documented address changes.

The initial QA state had eight stale EC2 and EIP attributes. The authorized
write persisted the observed association. Do not reuse the original drift
fingerprint. If a new plan reports drift, investigate it independently.
Compare the exact before/after values privately with the association ID,
allocation ID, instance, ENI, DNS and addresses. Only after independent review
of every field, supply the previously reviewed baseline fingerprint via
`-ReviewedDriftSha256` when running the mapping check. Never approve a digest
just because the current plan printed it. Use the same PowerShell edition for
both checks. Any additional, missing or different drift fails. A reviewed
fingerprint cannot allow a resource action.

## Authorized execution and post-checks

Stop at review until the [change policy](../governance/infrastructure-change-policy.md)
is satisfied. Recheck identity, state version, configuration hashes and the
image inventory. The following is only for the individually approved plan.
Never run a superseded baseline or an intermediate plan.

```powershell
Confirm-StockFlowQa
$approvedHash = Read-Host 'Independently approved SHA-256'
$version = aws s3api head-object @owner @flags --key $key --query VersionId --output text
if ($LASTEXITCODE -or $version -cne $snapshot.versionId -or
    (Get-FileHash -LiteralPath $plan).Hash -cne $approvedHash) { throw 'Review invalidated' }
terraform "-chdir=$qa" apply "-lock-timeout=60s" $plan
if ($LASTEXITCODE) { throw 'Stop and inspect current state before any recovery' }
terraform "-chdir=$qa" state list
terraform "-chdir=$qa" output -json ecr_repository_names
```

Verify the 14 IDs and 22 outputs against the prior snapshot and approved
changes. Check lineage, serial, object version, bucket protections and lock
release. Repeat the ECR comparison including untagged digests. Generate a new
locked plan with no expectations. Require exit 0 and preservation success.

Use the same initialized data directory for a plan and its approved execution.
If the reviewed procedure used an isolated `TF_DATA_DIR`, keep that override
local to the Terraform process and clear it in a `finally` block. Run
`Save-QaStateBackup.ps1` in a clean shell after verification. It reads the
checkout's QA backend metadata and downloads the exact S3 object version.
Confirm the new private snapshot and its recovery copy have the same checksum.

## Troubleshooting

- STS can succeed during an Academy service denial. Renew the active QA
  session and recheck service access. Never switch profiles to work around it.
- Stop on lock contention. Identify the owner and wait for its completion.
- Check the selected root, CLI pin and committed lock when provider checks fail.
- Any proposed ECR update requires inspection of tag casing, scan mode and
  encryption. A changed digest invalidates the previous evidence.
- A partial write requires a fresh inventory and incident review before any retry.
