"""Publish what a successful Quality Gates run of develop validated. Nothing is built again.

  python publish.py images --environment qa --run 123456789          Publish the images that changed
  python publish.py web    --environment qa --run 123456789          Publish the web files that changed
  Add --dry-run to only show what would change.

Each image has a tag with the hash of its source, so an image whose tag exists is not sent again.
"images" then writes the digests of all services to images.auto.tfvars.json, which Terraform reads.
The run of an earlier release gives the digests of that release, which is how to roll back.

Production never receives an image from GitHub. Its settings name the environment that it copies
from, with the same digests: --source-profile selects the credentials of that other account.
"""
import argparse
import base64
import hashlib
import json
import re
import subprocess
import tarfile
import tempfile
import time
import urllib.request
import zipfile
from pathlib import Path

import image_hash
from common import ENVIRONMENTS, Failure, command, connect, main, require, settings, web_bucket

REPOSITORY = "StockFlow-team/stockflow"
WORKFLOW = ".github/workflows/quality-gates.yml"
GATE = "StockFlow Release Gate"
INDEXES = ("application/vnd.oci.image.index.v1+json", "application/vnd.docker.distribution.manifest.list.v2+json")
MANIFESTS = ("application/vnd.oci.image.manifest.v1+json", "application/vnd.docker.distribution.manifest.v2+json")
DIGEST = re.compile(r"sha256:[0-9a-f]{64}")
CHUNK = 1024 * 1024
SCAN_SECONDS = 300


# GitHub

class Run:
    """A successful push to develop and its artifacts."""

    def __init__(self, identifier):
        require(re.fullmatch(r"[1-9][0-9]*", identifier), "The run is the number in its GitHub address.")
        self.id = identifier
        run = self.api(f"runs/{identifier}")
        require(run["path"] == WORKFLOW and run["event"] == "push" and run["head_branch"] == "develop"
                and run["head_repository"]["full_name"] == REPOSITORY,
                "Only a Quality Gates run of a push to develop can be published.")
        require(run["status"] == "completed" and run["conclusion"] == "success",
                f"The run is {run['conclusion'] or run['status']}, not successful.")
        self.commit, self.attempt = run["head_sha"], run["run_attempt"]
        jobs = self.api(f"runs/{identifier}/attempts/{self.attempt}/jobs?per_page=100")["jobs"]
        require([job["conclusion"] for job in jobs if job["name"] == GATE] == ["success"], f"{GATE} did not pass.")
        print(f"Run {identifier} attempt {self.attempt}: successful push of {self.commit} to develop")

    @staticmethod
    def api(path):
        return json.loads(command("gh", "api", f"repos/{REPOSITORY}/actions/{path}"))

    def download(self, name, directory):
        """Download an artifact, compare it with the digest that GitHub recorded and extract it."""
        found = [artifact for artifact in self.api(f"runs/{self.id}/artifacts?per_page=100&name={name}")["artifacts"]
                 if artifact["name"] == name and not artifact["expired"]]
        require(len(found) == 1, f"The artifact {name} expired or does not exist. Run the workflow again from GitHub: "
                                 "Re-run all jobs.")
        archive, target = Path(directory) / f"{name}.zip", Path(directory) / name
        print(f"Downloading {name} ({found[0]['size_in_bytes'] / 1e6:.0f} MB)")
        with archive.open("wb") as file:
            process = subprocess.run(["gh", "api", f"repos/{REPOSITORY}/actions/artifacts/{found[0]['id']}/zip"],
                                     stdout=file, stderr=subprocess.PIPE)
        require(process.returncode == 0, f"The download failed: {process.stderr.decode('utf-8', 'replace').strip()}")
        require(f"sha256:{file_hash(archive)}" == found[0]["digest"], f"{name} differs from the artifact that GitHub recorded.")
        with zipfile.ZipFile(archive) as content:
            content.extractall(target)
        archive.unlink()
        return target


def file_hash(path):
    value = hashlib.sha256()
    with Path(path).open("rb") as file:
        while chunk := file.read(CHUNK):
            value.update(chunk)
    return value.hexdigest()


def checksums(directory):
    """Read a SHA256SUMS file as names and hashes."""
    entries = {}
    for line in (Path(directory) / "SHA256SUMS").read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64}) [ *](?:\./)?(.+)", line)
        require(match and match[2] not in entries, "SHA256SUMS has an invalid line.")
        entries[match[2]] = match[1]
    return entries


def verify_files(files, expected):
    for name, value in expected.items():
        require((files / name).is_file() and file_hash(files / name) == value, f"{name} does not match its checksum.")


# Images

class Archive:
    """The images that the workflow exported with docker save, read without Docker."""

    def __init__(self, directory, run, tags):
        expected = checksums(directory)
        require(set(expected) == {"stockflow-images.tar", "images.tsv", "build-source.txt"}, "The artifact has unexpected files.")
        verify_files(directory, expected)
        source = (directory / "build-source.txt").read_text(encoding="utf-8").split()
        require(source == [run.commit, run.id, str(run.attempt), "push", "refs/heads/develop", REPOSITORY],
                "The artifact belongs to another build.")
        header, *rows = [line.split("\t") for line in (directory / "images.tsv").read_text(encoding="utf-8").splitlines()]
        self.rows = {row["service"]: row for row in (dict(zip(header, values)) for values in rows)}
        require({service: row["tag"] for service, row in self.rows.items()} == tags,
                "The hashes of the workflow differ from those of this commit.")
        self.commit = run.commit
        self.tar = tarfile.open(directory / "stockflow-images.tar")
        self.index = json.load(self.tar.extractfile("index.json"))

    def close(self):
        self.tar.close()

    def open(self, descriptor):
        return self.tar.extractfile("blobs/" + descriptor["digest"].replace(":", "/"))

    def read(self, descriptor):
        content = self.open(descriptor).read()
        require(f"sha256:{hashlib.sha256(content).hexdigest()}" == descriptor["digest"], "A file of the image is damaged.")
        return content

    def manifest(self, service):
        """Return the manifest of the executable image, as its exact bytes."""
        row = self.rows[service]
        found = [entry for entry in self.index["manifests"]
                 if entry.get("annotations", {}).get("io.containerd.image.name", "").removeprefix("docker.io/") == row["image"]]
        require(len(found) == 1, f"The archive does not have exactly one image of {service}.")
        descriptor, known = found[0], {found[0]["digest"]}
        if descriptor["mediaType"] in INDEXES:
            # The index also has the provenance of the build, which is not an image to run.
            found = [entry for entry in json.loads(self.read(descriptor))["manifests"]
                     if (entry["platform"]["os"], entry["platform"]["architecture"]) == ("linux", "amd64")]
            require(len(found) == 1, f"{service} does not have exactly one linux/amd64 image.")
            descriptor = found[0]
        require(descriptor["mediaType"] in MANIFESTS, f"{service} has an unknown kind of image.")
        content = self.read(descriptor)
        manifest = json.loads(content)
        known |= {descriptor["digest"], manifest["config"]["digest"]}
        require(row["imageId"] in known, f"{service} is not the image that the workflow tested.")
        config = json.loads(self.read(manifest["config"]))
        require((config["os"], config["architecture"]) == ("linux", "amd64")
                and config["config"]["Labels"]["org.opencontainers.image.revision"] == self.commit,
                f"{service} was built from another commit.")
        return content, descriptor["mediaType"]


class Registry:
    """The private repositories of one environment."""

    def __init__(self, config, session):
        self.account, self.client = config["account_id"], session.client("ecr")

    def call(self, operation, service, **arguments):
        return getattr(self.client, operation)(registryId=self.account, repositoryName=f"stockflow/{service}", **arguments)

    def digest(self, service, tag):
        """Return the digest of a tag, or None."""
        answer = self.call("batch_get_image", service, imageIds=[{"imageTag": tag}])
        if answer["images"]:
            return answer["images"][0]["imageId"]["imageDigest"]
        require(all(failure["failureCode"] == "ImageNotFound" for failure in answer["failures"]),
                f"The repository of {service} cannot be read.")
        return None

    def manifest(self, service, tag):
        answer = self.call("batch_get_image", service, imageIds=[{"imageTag": tag}], acceptedMediaTypes=list(MANIFESTS))
        require(answer["images"], f"{service} {tag} is not in the source environment.")
        image = answer["images"][0]
        return image["imageManifest"].encode(), image["imageManifestMediaType"]

    def open(self, service, descriptor):
        url = self.call("get_download_url_for_layer", service, layerDigest=descriptor["digest"])["downloadUrl"]
        return urllib.request.urlopen(url, timeout=60)

    def has(self, service, descriptor):
        layers = self.call("batch_check_layer_availability", service, layerDigests=[descriptor["digest"]])["layers"]
        return bool(layers) and layers[0]["layerAvailability"] == "AVAILABLE"

    def upload(self, service, descriptor, stream):
        """Send one file of an image in parts. ECR verifies its digest at the end."""
        upload = self.call("initiate_layer_upload", service)
        value, first = hashlib.sha256(), 0
        while part := read_part(stream, upload["partSize"]):
            value.update(part)
            self.call("upload_layer_part", service, uploadId=upload["uploadId"],
                      partFirstByte=first, partLastByte=first + len(part) - 1, layerPartBlob=part)
            first += len(part)
        require((first, f"sha256:{value.hexdigest()}") == (descriptor["size"], descriptor["digest"]),
                f"A file of {service} is damaged.")
        self.call("complete_layer_upload", service, uploadId=upload["uploadId"], layerDigests=[descriptor["digest"]])

    def publish(self, service, tag, content, media_type, source):
        """Send the files that the repository does not have, and the manifest as its original bytes."""
        manifest = json.loads(content)
        for descriptor in [manifest["config"], *manifest["layers"]]:
            if not self.has(service, descriptor):
                with source(descriptor) as stream:
                    self.upload(service, descriptor, stream)
        digest = f"sha256:{hashlib.sha256(content).hexdigest()}"
        # ECR rejects the image if the digest does not match these bytes.
        self.call("put_image", service, imageManifest=content.decode(), imageManifestMediaType=media_type,
                  imageTag=tag, imageDigest=digest)
        return digest

    def findings(self, service, digest, deadline):
        """Wait for the scan of an image and return its critical and high findings, or None."""
        while True:
            status = "PENDING"
            try:
                answer = self.call("describe_image_scan_findings", service, imageId={"imageDigest": digest})
                status = answer["imageScanStatus"]["status"]
            except Exception as error:
                # A new image has no scan for some seconds.
                if getattr(error, "response", {}).get("Error", {}).get("Code") != "ScanNotFoundException":
                    raise
            if status in ("COMPLETE", "ACTIVE"):
                counts = answer["imageScanFindings"].get("findingSeverityCounts", {})
                return counts.get("CRITICAL", 0), counts.get("HIGH", 0)
            if status not in ("IN_PROGRESS", "PENDING") or time.monotonic() > deadline:
                return None
            time.sleep(10)


def read_part(stream, size):
    """Read a complete part. A network stream can return less than it was asked for."""
    content = bytearray()
    while len(content) < size and (chunk := stream.read(min(CHUNK, size - len(content)))):
        content += chunk
    return bytes(content)


def publish_images(config, run, registry, source, dry_run, allow_critical, file):
    if not image_hash.has_commit(run.commit):
        raise Failure(f"This copy of the repository does not have {run.commit}. Run: git fetch origin develop")
    tags = image_hash.tags(run.commit)
    digests = {service: registry.digest(service, tag) for service, tag in tags.items()}
    missing = [service for service, digest in digests.items() if digest is None]
    for service, tag in tags.items():
        print(f"{'publish  ' if service in missing else 'unchanged'} {service} {tag}")
    if dry_run:
        print("Nothing was published. --dry-run only shows the changes.")
        return
    if missing and source:
        for service in missing:
            content, media_type = source.manifest(service, tags[service])
            digests[service] = registry.publish(service, tags[service], content, media_type,
                                                lambda descriptor: source.open(service, descriptor))
            print(f"Copied {service} {digests[service]}")
    elif missing:
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as directory:
            archive = Archive(run.download(f"stockflow-validated-images-{run.attempt}", directory), run, tags)
            try:
                for service in missing:
                    content, media_type = archive.manifest(service)
                    digests[service] = registry.publish(service, tags[service], content, media_type, archive.open)
                    print(f"Published {service} {digests[service]}")
            finally:
                archive.close()
    require(all(DIGEST.fullmatch(digest) for digest in digests.values()), "ECR returned an invalid digest.")

    critical, deadline = [], time.monotonic() + SCAN_SECONDS
    for service, digest in digests.items():
        found = registry.findings(service, digest, deadline)
        print(f"Scan of {service}: " + ("no result yet" if found is None else f"{found[0]} critical, {found[1]} high"))
        if found and found[0]:
            critical.append(service)
    require(not critical or allow_critical,
            f"Critical vulnerabilities in {', '.join(critical)}. Investigate them. --allow-critical accepts them.")

    file.write_text(json.dumps({"images": digests}, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"Digests of {len(digests)} services written to {file.name}. The next Terraform plan uses them.")


# Web

TYPES = {
    ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
    ".svg": "image/svg+xml", ".png": "image/png", ".jpg": "image/jpeg", ".webp": "image/webp",
    ".woff": "font/woff", ".woff2": "font/woff2",
}
# The public entry serves only these paths.
WEB_PATH = re.compile(r"index\.html|favicon\.svg|icons\.svg|assets/(?:[\w-]+/)*[\w-][\w.-]*", re.ASCII)


def verify_web(site, integrity, run):
    source = (integrity / "build-source.txt").read_text(encoding="utf-8").split()
    require(source == [run.commit, run.id], "The web files belong to another build.")
    expected = checksums(integrity)
    unknown = [name for name in expected if not WEB_PATH.fullmatch(name) or Path(name).suffix not in TYPES]
    require(not unknown, f"The public entry does not serve {unknown}.")
    require("index.html" in expected, "The web files have no index.html.")
    verify_files(site, expected)
    found = {path.relative_to(site).as_posix() for path in site.rglob("*") if path.is_file()}
    require(found == set(expected), f"Files without a checksum: {sorted(found - set(expected))}")
    return expected


def stored_hash(client, bucket, name):
    """Return the checksum and the type of a published file, or None."""
    try:
        head = client.head_object(Bucket=bucket, Key=name, ChecksumMode="ENABLED")
    except Exception as error:
        if getattr(error, "response", {}).get("Error", {}).get("Code") not in ("404", "NoSuchKey", "NotFound"):
            raise
        return None
    return head.get("ChecksumSHA256"), head["ContentType"]


def publish_web(config, run, client, dry_run):
    bucket = web_bucket(config)
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as directory:
        integrity = run.download("stockflow-web-integrity", directory)
        site = run.download("stockflow-web-build", directory)
        expected = verify_web(site, integrity, run)
        changed = 0
        # index.html goes last, so a visitor never receives a page without its files.
        for name in sorted(expected, key=lambda name: (name == "index.html", name)):
            checksum = base64.b64encode(bytes.fromhex(expected[name])).decode()
            if stored_hash(client, bucket, name) == (checksum, TYPES[Path(name).suffix]):
                print(f"unchanged {name}")
                continue
            changed += 1
            print(f"{'upload   ' if dry_run else 'uploaded '} {name}")
            if not dry_run:
                client.put_object(
                    Bucket=bucket, Key=name, Body=(site / name).read_bytes(), ContentType=TYPES[Path(name).suffix],
                    ChecksumSHA256=checksum, ServerSideEncryption="AES256",
                    # The names of the assets contain their hash. The other files keep their name.
                    CacheControl="public,max-age=31536000,immutable" if name.startswith("assets/") else "no-cache")
    print(f"{changed} of {len(expected)} files {'would change' if dry_run else 'changed'} in {bucket}.")


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", choices=["images", "web"])
    parser.add_argument("--environment", required=True, choices=["qa", "production"])
    parser.add_argument("--run", required=True, help="number of a successful Quality Gates run of develop")
    parser.add_argument("--dry-run", action="store_true", help="only show what would change")
    parser.add_argument("--source-profile", help="AWS profile of the environment to copy from, for production")
    parser.add_argument("--allow-critical", action="store_true", help="accept critical findings that were investigated")
    options = parser.parse_args()

    config = settings(options.environment)
    session = connect(config)
    release = Run(options.run)
    if options.what == "web":
        publish_web(config, release, session.client("s3"), options.dry_run)
        return
    source = None
    if config.get("promote_from"):
        require(options.source_profile, f"{options.environment} copies the images of {config['promote_from']}. Add --source-profile.")
        origin = settings(config["promote_from"])
        source = Registry(origin, connect(origin, options.source_profile))
    publish_images(config, release, Registry(config, session), source, options.dry_run, options.allow_critical,
                   ENVIRONMENTS / options.environment / "images.auto.tfvars.json")


if __name__ == "__main__":
    main(run)
