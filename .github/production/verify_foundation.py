"""Verify the first cumulative promotion using the verifier checked out from QA."""

import json
import os
import subprocess
from pathlib import Path

REPO = "StockFlow-team/stockflow"
BASE = "e85d1d138a1bd7a9e0bce4276d942215ddc1f3a0"
INITIAL = "c2ef5cf6fbc1c9d321ed35f0696f904a64d839ab"
WORKFLOW = ".github/workflows/quality-gates.yml"
TEMPLATE = ".github/production/foundation.yml"
QA_FILES = {
    ".editorconfig", ".gitattributes", ".gitignore", ".gitmessage",
    ".github/pull_request_template.md", ".github/production/verify_foundation.py",
    "docs/architecture/sprint-03-decisions.md",
    "docs/governance/production-approval-policy.md",
    "docs/governance/release-governance.md",
    "apps/desktop/.gitkeep", "apps/mobile/.gitkeep", "apps/web/.gitkeep",
    "automation/n8n/.gitkeep", "contracts/events/.gitkeep", "contracts/proto/.gitkeep",
    "docs/architecture/.gitkeep", "docs/governance/.gitkeep", "docs/planning/.gitkeep",
    "docs/runbooks/.gitkeep", "infrastructure/docker/.gitkeep", "infrastructure/kubernetes/.gitkeep",
}
EMPTY_SERVICES = {"services/product-catalog/.gitkeep", "services/inventory-management/.gitkeep"}
QA_JOBS = {
    "Backend - product-catalog", "Backend - inventory-management",
    "Backend - identity-management", "Backend - expiration-management",
    "Frontend - Lint and Build", "Runtime - Functional, E2E and Load", "StockFlow Release Gate",
}


def require(condition, reason):
    if not condition:
        raise SystemExit(reason)


def git(*args):
    return subprocess.check_output(["git", *args], encoding="utf-8").rstrip("\n")


def tree(ref):
    # Include mode, object type and object ID. Compare the entire candidate, including hidden files.
    return {name: entry for entry, name in
            (line.split("\t", 1) for line in git("ls-tree", "-r", ref).splitlines())}


def verify_tree(candidate, source):
    git("merge-base", "--is-ancestor", INITIAL, source)
    qa = tree(source)
    initial = tree(INITIAL)
    expected = {path: qa[path] for path in QA_FILES}
    expected.update({path: initial[path] for path in EMPTY_SERVICES})
    expected["README.md"] = tree(BASE)["README.md"]
    expected[WORKFLOW] = qa[TEMPLATE]
    actual = tree(candidate)
    changed = sorted(path for path in actual.keys() | expected.keys()
                     if actual.get(path) != expected.get(path))
    require(not changed, f"Outside the approved foundation scope: {changed}")
    git("diff", "--check", BASE, candidate)


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{REPO}/actions/{path}"]))


def verify_evidence(source):
    runs = api(f"runs?branch=qa&event=push&head_sha={source}&per_page=100")
    matches = [run for run in runs["workflow_runs"] if run["path"] == WORKFLOW]
    require(len(matches) == 1, "Expected one Quality Gates push run for this QA commit.")
    run = matches[0]
    require(run["head_repository"]["full_name"] == REPO and run["head_branch"] == "qa"
            and run["event"] == "push" and run["head_sha"] == source
            and run["status"] == "completed" and run["conclusion"] == "success",
            "Missing successful Quality Gates evidence for this QA commit.")
    jobs = api(f"runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100")
    require(jobs["total_count"] == len(jobs["jobs"]), "Incomplete job evidence.")
    for name in QA_JOBS:
        results = [job["conclusion"] for job in jobs["jobs"] if job["name"] == name]
        require(results == ["success"], f"Missing, ambiguous or failed QA job: {name}")
    print(f"Full QA evidence for {source}: {run['html_url']} attempt {run['run_attempt']}")


def verify_pr(pr):
    head, base = pr["head"], pr["base"]
    require(head["repo"]["full_name"] == base["repo"]["full_name"] == REPO
            and head["ref"] == "qa-release" and base["ref"] == "main",
            "Expected the same-repository qa-release to main promotion.")
    require(base["sha"] == BASE == git("rev-parse", "origin/main")
            and head["sha"] == git("rev-parse", "origin/qa-release"),
            "Stale candidate or unexpected production baseline.")
    git("merge-base", "--is-ancestor", BASE, head["sha"])
    source = git("rev-parse", "origin/qa")
    pin = git("show", "-s", "--format=%(trailers:key=QA-Source,valueonly)", head["sha"])
    require(pin == source == git("rev-parse", "HEAD"), "The QA pin must match the reviewed QA checkout.")
    verify_tree(head["sha"], source)
    verify_evidence(source)
    print(f"Foundation scope and provenance verified for {head['sha']}.")


if __name__ == "__main__":
    verify_pr(json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))["pull_request"])
