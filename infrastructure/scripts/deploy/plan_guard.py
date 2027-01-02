"""Summarize a saved Terraform plan and stop if it would lose data.

  python plan_guard.py --environment qa qa.tfplan

It fails if the plan deletes, replaces or forgets a database, a secret, a bucket, a repository, or
the server of the brokers and its disk. It prints names only, because a plan can contain private values.
"""
import argparse
import json
from collections import Counter
from pathlib import Path

from common import ENVIRONMENTS, Failure, command, main, require

PROTECTED = {
    "aws_db_instance": "database",
    "aws_secretsmanager_secret": "secret",
    "aws_s3_bucket": "bucket",
    "aws_ecr_repository": "repository",
    "aws_instance": "server",
    "aws_ebs_volume": "disk",
    "aws_volume_attachment": "disk",
}
NAMES = {
    ("create",): "create", ("update",): "update", ("delete",): "DELETE", ("forget",): "FORGET",
    ("delete", "create"): "REPLACE", ("create", "delete"): "REPLACE", ("create", "forget"): "REPLACE",
}


def review(plan):
    """Return the lines of the summary and the protected resources that the plan would lose."""
    require(not plan.get("errored") and plan.get("complete", True), "The plan is not complete.")
    changes, counts, lost = [], Counter(), []
    for item in plan.get("resource_changes", []):
        actions = tuple(item["change"]["actions"])
        if actions in (("no-op",), ("read",)):
            continue
        name = NAMES.get(actions, " ".join(actions))
        counts[name] += 1
        reason = f" because of {', '.join(paths)}" if (paths := replacement_paths(item)) else ""
        changes.append((name, f"{name:8} {item['address']}{reason}"))
        if item["type"] in PROTECTED and name not in ("create", "update"):
            lost.append(f"{PROTECTED[item['type']]} {item['address']}")
    lines = [line for _, line in sorted(changes)]
    moved = sum("previous_address" in item for item in plan.get("resource_changes", []))
    lines.append(", ".join(f"{count} {name}" for name, count in sorted(counts.items())) or "No changes.")
    if moved:
        lines.append(f"{moved} resources only change their address in the state.")
    stopped = [item for item in plan.get("resource_changes", [])
               if item["type"] == "aws_ecs_service" and item["change"]["actions"] == ["delete"]]
    if stopped:
        lines.append(f"WARNING: {len(stopped)} services would disappear. Is images.auto.tfvars.json missing? Run publish.py images.")
    return lines, lost


def replacement_paths(item):
    return [".".join(str(part) for part in path) for path in item["change"].get("replace_paths", [])]


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--environment", required=True, choices=["qa", "production"])
    parser.add_argument("plan", type=Path, help="file that terraform plan -out created")
    options = parser.parse_args()

    plan = json.loads(command("terraform", f"-chdir={ENVIRONMENTS / options.environment}", "show", "-json", options.plan.resolve()))
    lines, lost = review(plan)
    print("\n".join(lines))
    if lost:
        raise Failure("The plan would lose " + "; ".join(lost) + ". Do not apply it.")
    print("The plan keeps every database, secret, bucket, repository and the server.")


if __name__ == "__main__":
    main(run)
