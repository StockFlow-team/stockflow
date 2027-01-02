"""The publication with simulated GitHub, ECR and S3. Nothing here uses the network."""
import base64
import contextlib
import hashlib
import io
import json
import tarfile
import tempfile
import types
import unittest
import zipfile
from pathlib import Path
from unittest import mock

import support  # noqa: F401
import publish
from common import Failure

COMMIT = "c" * 40
RUN = "4242"
TAGS = {name: f"src-{letter * 40}" for name, letter in
        (("product-catalog", "a"), ("inventory-management", "b"), ("identity-management", "d"))}
OCI = "application/vnd.oci.image."


def digest(content):
    return f"sha256:{hashlib.sha256(content).hexdigest()}"


class AwsError(Exception):
    def __init__(self, code):
        super().__init__(code)
        self.response = {"Error": {"Code": code}}


class Images:
    """Build the archive that docker save writes, with a shared layer and a provenance entry per image."""

    def __init__(self, services, commit=COMMIT, architecture="amd64"):
        self.blobs, self.rows, self.manifests, entries = {}, [], {}, []
        for service in services:
            layers = [self.add(content, f"{OCI}layer.v1.tar+gzip") for content in (b"base" * 5000, service.encode())]
            config = self.add(json.dumps({"os": "linux", "architecture": architecture, "config": {"Labels": {
                "org.opencontainers.image.revision": commit}}}).encode(), f"{OCI}config.v1+json")
            # Unusual spacing proves that the original bytes travel, not a new serialization.
            manifest = json.dumps({"schemaVersion": 2, "config": config, "layers": layers}, indent=3).encode()
            self.manifests[service] = manifest
            executable = {**self.add(manifest, f"{OCI}manifest.v1+json"), "platform": {"os": "linux", "architecture": architecture}}
            provenance = {**self.add(b"{}", f"{OCI}manifest.v1+json"), "platform": {"os": "unknown", "architecture": "unknown"}}
            index = self.add(json.dumps({"manifests": [executable, provenance]}).encode(), f"{OCI}index.v1+json")
            image = f"stockflow/{service}:0.1.0-local"
            entries.append({**index, "annotations": {"io.containerd.image.name": f"docker.io/{image}"}})
            self.rows.append([service, image, index["digest"], "linux/amd64", TAGS[service]])
        self.index = json.dumps({"schemaVersion": 2, "manifests": entries}).encode()

    def add(self, content, media_type):
        self.blobs[digest(content)] = content
        return {"mediaType": media_type, "digest": digest(content), "size": len(content)}

    def files(self):
        tar = io.BytesIO()
        with tarfile.open(fileobj=tar, mode="w") as archive:
            for name, content in {"index.json": self.index, **{
                    "blobs/" + key.replace(":", "/"): value for key, value in self.blobs.items()}}.items():
                entry = tarfile.TarInfo(name)
                entry.size = len(content)
                archive.addfile(entry, io.BytesIO(content))
        rows = [["service", "image", "imageId", "platform", "tag"], *self.rows]
        files = {
            "stockflow-images.tar": tar.getvalue(),
            "images.tsv": "".join("\t".join(row) + "\n" for row in rows).encode(),
            "build-source.txt": f"{COMMIT}\n{RUN}\n1\npush\nrefs/heads/develop\n{publish.REPOSITORY}\n".encode(),
        }
        files["SHA256SUMS"] = "".join(f"{hashlib.sha256(content).hexdigest()}  {name}\n" for name, content in files.items()).encode()
        return files


def web(**changes):
    files = {"index.html": b"<html>", "favicon.svg": b"<svg/>", "icons.svg": b"<svg></svg>", "assets/index-abc.js": b"run()", **changes}
    sums = "".join(f"{hashlib.sha256(content).hexdigest()}  ./{name}\n" for name, content in files.items())
    return {"stockflow-web-build": files,
            "stockflow-web-integrity": {"SHA256SUMS": sums.encode(), "build-source.txt": f"{COMMIT}\n{RUN}\n".encode()}}


class GitHub:
    """Replaces the gh command."""

    def __init__(self, artifacts, **changes):
        self.run = {"path": publish.WORKFLOW, "event": "push", "head_branch": "develop", "status": "completed", "conclusion": "success",
                    "head_repository": {"full_name": publish.REPOSITORY}, "head_sha": COMMIT, "run_attempt": 1, **changes}
        self.gate, self.downloads, self.archives = "success", [], {}
        for name, files in artifacts.items():
            content = io.BytesIO()
            with zipfile.ZipFile(content, "w") as archive:
                for file, data in files.items():
                    archive.writestr(file, data)
            self.archives[name] = content.getvalue()
        self.digests = {name: digest(content) for name, content in self.archives.items()}

    def command(self, *arguments):
        path = arguments[2].split("/actions/", 1)[1]
        if "/jobs" in path:
            return json.dumps({"jobs": [{"name": publish.GATE, "conclusion": self.gate}]})
        if "/artifacts" in path:
            return json.dumps({"artifacts": [
                {"id": name, "name": name, "expired": False, "size_in_bytes": len(content), "digest": self.digests[name]}
                for name, content in self.archives.items() if path.endswith(f"name={name}")]})
        return json.dumps(self.run)

    def download(self, arguments, stdout, stderr):
        name = arguments[2].split("/")[-2]
        self.downloads.append(name)
        stdout.write(self.archives[name])
        return types.SimpleNamespace(returncode=0, stderr=b"")


class Ecr:
    """The calls of the ECR API that the script uses, with the checks of the real service."""

    def __init__(self, critical=0):
        self.tags, self.manifests, self.layers, self.uploads, self.critical = {}, {}, {}, {}, critical

    def batch_get_image(self, registryId, repositoryName, imageIds, acceptedMediaTypes=None):
        found = self.tags.get((repositoryName, imageIds[0]["imageTag"]))
        if not found:
            return {"images": [], "failures": [{"failureCode": "ImageNotFound"}]}
        content, media_type = self.manifests[repositoryName, found]
        return {"images": [{"imageId": {"imageDigest": found}, "imageManifest": content, "imageManifestMediaType": media_type}], "failures": []}

    def batch_check_layer_availability(self, registryId, repositoryName, layerDigests):
        known = (repositoryName, layerDigests[0]) in self.layers
        return {"layers": [{"layerAvailability": "AVAILABLE" if known else "UNAVAILABLE"}]}

    def initiate_layer_upload(self, registryId, repositoryName):
        self.uploads[str(len(self.uploads))] = b""
        return {"uploadId": str(len(self.uploads) - 1), "partSize": 8000}

    def upload_layer_part(self, registryId, repositoryName, uploadId, partFirstByte, partLastByte, layerPartBlob):
        if partFirstByte != len(self.uploads[uploadId]) or partLastByte - partFirstByte + 1 != len(layerPartBlob):
            raise AwsError("InvalidLayerPartException")
        self.uploads[uploadId] += layerPartBlob

    def complete_layer_upload(self, registryId, repositoryName, uploadId, layerDigests):
        if digest(self.uploads[uploadId]) != layerDigests[0]:
            raise AwsError("InvalidLayerException")
        self.layers[repositoryName, layerDigests[0]] = self.uploads[uploadId]

    def put_image(self, registryId, repositoryName, imageManifest, imageManifestMediaType, imageTag, imageDigest):
        manifest = json.loads(imageManifest)
        if digest(imageManifest.encode()) != imageDigest:
            raise AwsError("ImageDigestDoesNotMatchException")
        if any((repositoryName, item["digest"]) not in self.layers for item in [manifest["config"], *manifest["layers"]]):
            raise AwsError("LayersNotFoundException")
        if (repositoryName, imageTag) in self.tags:
            raise AwsError("ImageTagAlreadyExistsException")
        self.tags[repositoryName, imageTag] = imageDigest
        self.manifests[repositoryName, imageDigest] = (imageManifest, imageManifestMediaType)

    def describe_image_scan_findings(self, registryId, repositoryName, imageId):
        return {"imageScanStatus": {"status": "COMPLETE"}, "imageScanFindings": {"findingSeverityCounts": {"CRITICAL": self.critical}}}

    def get_download_url_for_layer(self, registryId, repositoryName, layerDigest):
        return {"downloadUrl": (repositoryName, layerDigest)}


class S3:
    def __init__(self):
        self.objects, self.order = {}, []

    def head_object(self, Bucket, Key, ChecksumMode):
        if (Bucket, Key) not in self.objects:
            raise AwsError("404")
        return self.objects[Bucket, Key]

    def put_object(self, Bucket, Key, Body, ContentType, ChecksumSHA256, ServerSideEncryption, CacheControl):
        if base64.b64encode(hashlib.sha256(Body).digest()).decode() != ChecksumSHA256:
            raise AwsError("BadDigest")
        self.objects[Bucket, Key] = {"ChecksumSHA256": ChecksumSHA256, "ContentType": ContentType, "CacheControl": CacheControl}
        self.order.append(Key)


class PublishTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.file = Path(directory.name) / "images.auto.tfvars.json"
        self.config = {"environment": "qa", "account_id": "1" * 12}
        self.ecr, self.s3 = Ecr(), S3()

    def start(self, github):
        for target, replacement in (("command", github.command), ("subprocess.run", github.download)):
            patcher = mock.patch(f"publish.{target}", replacement)
            patcher.start()
            self.addCleanup(patcher.stop)
        for name, value in (("tags", TAGS), ("has_commit", True)):
            patcher = mock.patch.object(publish.image_hash, name, return_value=value)
            patcher.start()
            self.addCleanup(patcher.stop)
        with contextlib.redirect_stdout(io.StringIO()):
            return publish.Run(RUN)

    def images(self, github, registry=None, source=None, dry_run=False, allow_critical=False):
        run = self.start(github)
        registry = registry or publish.Registry(self.config, types.SimpleNamespace(client=lambda _: self.ecr))
        with contextlib.redirect_stdout(io.StringIO()) as output:
            publish.publish_images(self.config, run, registry, source, dry_run, allow_critical, self.file)
        return output.getvalue()

    def site(self, github, dry_run=False):
        run = self.start(github)
        with contextlib.redirect_stdout(io.StringIO()) as output:
            publish.publish_web(self.config, run, self.s3, dry_run)
        return output.getvalue()

    def artifact(self, images=None, **changes):
        files = {**(images or Images(TAGS)).files(), **changes}
        return {"stockflow-validated-images-1": files}

    def test_publishes_the_exact_images_and_writes_their_digests(self):
        images = Images(TAGS)
        self.images(GitHub(self.artifact(images)))
        expected = {service: digest(manifest) for service, manifest in images.manifests.items()}
        self.assertEqual(json.loads(self.file.read_text()), {"images": expected})
        self.assertEqual({name: self.ecr.tags[f"stockflow/{name}", tag] for name, tag in TAGS.items()}, expected)

    def test_sends_only_the_images_without_a_tag(self):
        self.images(GitHub(self.artifact()))
        kept = self.ecr.tags.pop(("stockflow/product-catalog", TAGS["product-catalog"]))
        uploads, github = len(self.ecr.uploads), GitHub(self.artifact())
        output = self.images(github)
        self.assertIn("publish   product-catalog", output)
        self.assertIn("unchanged inventory-management", output)
        self.assertEqual(len(self.ecr.uploads), uploads, "Every layer was already there")
        self.assertEqual(self.ecr.tags["stockflow/product-catalog", TAGS["product-catalog"]], kept)

    def test_an_old_release_needs_no_artifact(self):
        self.images(GitHub(self.artifact()))
        written = self.file.read_text()
        self.file.unlink()
        github = GitHub({})
        self.images(github)
        self.assertEqual((self.file.read_text(), github.downloads), (written, []))

    def test_dry_run_changes_nothing(self):
        github = GitHub(self.artifact())
        self.assertIn("publish   product-catalog", self.images(github, dry_run=True))
        self.assertEqual((self.ecr.tags, self.file.exists(), github.downloads), ({}, False, []))

    def test_rejects_a_run_that_is_not_a_successful_push_to_develop(self):
        for change in ({"conclusion": "failure"}, {"status": "in_progress", "conclusion": None}, {"event": "pull_request"}, {"head_branch": "qa"},
                       {"path": ".github/workflows/other.yml"}, {"head_repository": {"full_name": "someone/stockflow"}}):
            with self.subTest(change), self.assertRaises(Failure):
                self.start(GitHub({}, **change))
        github = GitHub({})
        github.gate = "failure"
        with self.assertRaises(Failure):
            self.start(github)

    def test_rejects_a_changed_artifact(self):
        other = Images(TAGS, commit="e" * 40)
        wrong_rows = Images(TAGS)
        wrong_rows.rows[0][2] = "sha256:" + "0" * 64
        wrong_tag = Images(TAGS)
        wrong_tag.rows[0][4] = "src-" + "0" * 40
        damaged = Images(TAGS)
        layer = next(key for key, value in damaged.blobs.items() if value == b"product-catalog")
        damaged.blobs[layer] = b"product-catalOg"
        for name, artifact in {
            "checksum": self.artifact(**{"images.tsv": b"changed"}),
            "another commit": self.artifact(other),
            "another platform": self.artifact(Images(TAGS, architecture="arm64")),
            "another image": self.artifact(wrong_rows),
            "another source": self.artifact(wrong_tag),
            "damaged layer": self.artifact(damaged),
            "extra file": self.artifact(**{"SHA256SUMS": Images(TAGS).files()["SHA256SUMS"] + b"0" * 64 + b"  extra\n"}),
        }.items():
            with self.subTest(name):
                self.ecr = Ecr()
                with self.assertRaises(Failure):
                    self.images(GitHub(artifact))
                self.assertFalse(self.file.exists())
                self.assertNotIn("stockflow/product-catalog", [repository for repository, _ in self.ecr.tags])

    def test_rejects_an_archive_that_github_did_not_record(self):
        github = GitHub(self.artifact())
        github.digests["stockflow-validated-images-1"] = "sha256:" + "0" * 64
        with self.assertRaisesRegex(Failure, "differs from the artifact"):
            self.images(github)

    def test_a_critical_finding_needs_a_decision(self):
        self.ecr.critical = 1
        with self.assertRaisesRegex(Failure, "Critical vulnerabilities"):
            self.images(GitHub(self.artifact()))
        self.assertFalse(self.file.exists())
        self.images(GitHub(self.artifact()), allow_critical=True)
        self.assertTrue(self.file.exists())

    def test_production_copies_the_same_digests_from_qa(self):
        self.images(GitHub(self.artifact()))
        approved, qa = json.loads(self.file.read_text()), self.ecr
        self.file.unlink()
        production = Ecr()
        source, target = (publish.Registry({"account_id": account}, types.SimpleNamespace(client=lambda _, client=client: client))
                          for account, client in (("1" * 12, qa), ("2" * 12, production)))
        github = GitHub({})
        with mock.patch("publish.urllib.request.urlopen", lambda url, timeout: io.BytesIO(qa.layers[url])):
            self.images(github, target, source)
        self.assertEqual(json.loads(self.file.read_text()), approved)
        self.assertEqual((production.tags, github.downloads), (qa.tags, []))

    def test_web_uploads_changes_and_the_page_last(self):
        self.site(GitHub(web()))
        self.assertEqual(self.s3.order, ["assets/index-abc.js", "favicon.svg", "icons.svg", "index.html"])
        bucket = f"stockflow-qa-web-{'1' * 12}"
        self.assertIn("immutable", self.s3.objects[bucket, "assets/index-abc.js"]["CacheControl"])
        self.assertEqual(self.s3.objects[bucket, "index.html"]["CacheControl"], "no-cache")
        self.s3.order.clear()
        self.site(GitHub(web()))
        self.assertEqual(self.s3.order, [])
        self.site(GitHub(web(**{"index.html": b"<html>2", "assets/index-def.js": b"run(2)"})))
        self.assertEqual(self.s3.order, ["assets/index-def.js", "index.html"])

    def test_web_dry_run_and_invalid_files(self):
        self.assertIn("upload    index.html", self.site(GitHub(web()), dry_run=True))
        unlisted = web()
        unlisted["stockflow-web-build"]["secret.txt"] = b"x"
        changed = web()
        changed["stockflow-web-build"]["index.html"] = b"changed"
        for artifacts in (web(**{"admin.html": b"x"}), web(**{"assets/../index.js": b"x"}), unlisted, changed):
            with self.assertRaises(Failure):
                self.site(GitHub(artifacts))
        self.assertEqual(self.s3.objects, {})


if __name__ == "__main__":
    unittest.main()
