# StockFlow QA public web access

Run the examples from the repository root in Windows PowerShell 5.1 with
GitHub CLI and AWS CLI v2. Use the QA profile `stockflow-qa` in `us-east-1`
with an active Academy session. Keep release files outside Git.

## Publish the approved frontend

Choose a successful Quality Gates push to `develop`. Use its full commit SHA
and run ID. Download the two artifacts from that same run to fresh folders.

```powershell
$run = Read-Host 'Approved run ID'
$commit = Read-Host 'Approved full commit SHA'
$release = Join-Path $HOME "StockFlow-releases/web-$run"
$build = @{
    RunId          = $run
    ExpectedCommit = $commit
    SitePath       = Join-Path $release 'site'
    IntegrityPath  = Join-Path $release 'integrity'
}
gh run download $run --repo StockFlow-team/stockflow --name stockflow-web-build --dir $build.SitePath
if ($LASTEXITCODE) { throw 'Build download failed' }
gh run download $run --repo StockFlow-team/stockflow --name stockflow-web-integrity --dir $build.IntegrityPath
if ($LASTEXITCODE) { throw 'Metadata download failed' }
& .\infrastructure\scripts\release\Publish-QaWeb.ps1 @build
```

The default command checks `build-source.txt` and `SHA256SUMS` locally.
For an authorized publication, use the QA outputs `web_bucket` and `web_url`.
The API ID is the first hostname label of `web_url`.

```powershell
$bucket = Read-Host 'QA frontend bucket'
$apiId = Read-Host 'QA HTTP API ID'
& .\infrastructure\scripts\release\Publish-QaWeb.ps1 @build -BucketName $bucket -ApiId $apiId -Publish
```

Publication rechecks the run and its integrity artifact on GitHub, the QA
account, default stage, encryption, public access block and policy status.
It verifies checksums and MIME types, skips matching objects and uploads
`index.html` last. Existing assets are immutable. For an approved update to
the HTML or root SVG files, add `-UpdateEntryPoints` to the publication command.
Writes to existing entry points use the current ETag. Old assets remain available.

## Sign in for a demonstration

An authorized operator with access to the QA signing secret can issue a token
for a **demo tenant**. Reuse the same UUID to see that tenant's existing data.

```powershell
$tenant = [Guid](Read-Host 'QA demo tenant UUID')
& .\infrastructure\scripts\release\New-QaWebAccessKey.ps1 -TenantId $tenant -LifetimeMinutes 60
```

Keep AWS CLI history, clipboard history and clipboard sync disabled. The script
reads the current shared key from Secrets Manager and copies only the signed
JWT. Paste it into **Access Key** at `web_url` and select **Sign in**. The client
adds `Bearer`. Clear the clipboard after use. Tokens last 1–60 minutes and
grant `catalog.read`, `catalog.write`, `inventory.read` and `inventory.write`.

## Bucket ownership and TLS

AWS Academy denies `s3:GetBucketObjectLockConfiguration`. The QA web bucket
is managed externally through authorized S3 operations. The `removed` block
with `destroy = false` handed off the bucket without deleting it. Keep its
name in `web_bucket_name` alongside the existing QA service inputs and
`web_enabled = true`. Never use the state bucket. Maintain SSE-S3 and all four
Block Public Access settings. Terraform manages the access block, bucket
policy and dedicated S3 interface endpoint. Anonymous reads are limited to
the frontend paths through that endpoint.

The browser uses HTTPS to API Gateway. The VPC Link carries HTTP, including
the bearer header, to the internal ALB on port 80. Security groups restrict
that hop to the link. The ALB uses HTTPS to S3 and both services, but
[does not validate target certificates](https://docs.aws.amazon.com/elasticloadbalancing/latest/application/load-balancer-target-groups.html).
Catalog and Inventory still validate JWTs. Private gRPC TLS on port 9091
continues through the separate NLB.
