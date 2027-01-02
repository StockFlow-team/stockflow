"""Identify the image of each service by the files that affect it.

The hash comes from the objects of a commit, not from the files on disk, so the same commit gives
the same hash on Windows and Linux. Usage: python image_hash.py [commit]

It covers the production source and build files of the service, the contracts that its build reads
and its part of Dockerfile.ci. Tests, documentation, local scripts and local Dockerfiles do not count.
To take new system packages without any other change, edit the revision comment of Dockerfile.ci.
"""
import hashlib
import re
import sys

from common import Failure, ROOT, command, main, require

PACKAGING = "infrastructure/docker/Dockerfile.ci"
IGNORED = re.compile(r"(src/test/.*|scripts/.*|.*\.md|Dockerfile|Dockerfile\.dockerignore|\.gitkeep|gradlew\.bat)")


def git(*arguments):
    return command("git", "-C", ROOT, *arguments)


def has_commit(commit):
    try:
        git("cat-file", "-e", f"{commit}^{{commit}}")
        return True
    except Failure:
        return False


def tree(commit, path):
    """Return the mode and the object of each file under a path."""
    entries = git("-c", "core.quotepath=off", "ls-tree", "-r", commit, "--", path).splitlines()
    return {name: details for details, name in (entry.split("\t", 1) for entry in entries)}


def services(commit):
    return sorted({path.split("/")[1] for path in tree(commit, "services") if path.endswith("/build.gradle.kts")})


def packaging(commit, service):
    """Return the shared stages of the Dockerfile and the stage of this service."""
    lines = re.split(r"^(?=FROM )", git("show", f"{commit}:{PACKAGING}"), flags=re.M)
    stages = {match[1]: stage for stage in lines if (match := re.match(r"FROM \S+ AS (\S+)", stage))}
    require(service in stages, f"{PACKAGING} has no stage for {service}")
    chosen, name = [lines[0]], service
    while name in stages:
        chosen.append(stages[name])
        name = re.match(r"FROM (\S+)", stages[name])[1]
    return "\n".join(stage.strip() for stage in chosen)


def tag(commit, service):
    root = f"services/{service}/"
    files = {path: details for path, details in tree(commit, root).items() if not IGNORED.fullmatch(path[len(root):])}
    require(files, f"{commit} has no service {service}")
    build = git("show", f"{commit}:{root}build.gradle.kts")
    for shared in re.findall(r'srcDir\("\.\./\.\./([^"]+)"\)', build):
        contracts = tree(commit, shared)
        require(contracts, f"{service} reads {shared}, which does not exist")
        files.update(contracts)
    content = "\n".join(f"{details}\t{path}" for path, details in sorted(files.items()))
    return "src-" + hashlib.sha256(f"{content}\n{packaging(commit, service)}".encode()).hexdigest()[:40]


def tags(commit):
    return {service: tag(commit, service) for service in services(commit)}


def run():
    for service, value in tags(sys.argv[1] if len(sys.argv) > 1 else "HEAD").items():
        print(f"{service}\t{value}")


if __name__ == "__main__":
    main(run)
