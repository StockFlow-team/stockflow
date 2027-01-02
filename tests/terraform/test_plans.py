"""Validate both environments offline, run their Terraform tests and read the complete plans.

Assertions inside a test cannot see nested modules or planned actions. This script can: it checks
what a new digest changes, that production keeps its server, and that QA has no public port.
It uses its own data directory, so the backend of a working copy stays as it is.
"""
import json
import os
import subprocess
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOTS = Path(__file__).resolve().parents[2] / "infrastructure/terraform/environments"
DATA = Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir())) / "stockflow-terraform"


def terraform(environment, *arguments):
    # Terraform shares the downloaded provider between both environments.
    cache = DATA / "providers"
    cache.mkdir(parents=True, exist_ok=True)
    return subprocess.run(["terraform", f"-chdir={ROOTS / environment}", *arguments],
                          capture_output=True, text=True, encoding="utf-8",
                          env={**os.environ, "TF_DATA_DIR": str(DATA / environment), "TF_PLUGIN_CACHE_DIR": str(cache)})


def prepare(environment):
    for arguments in (["init", "-backend=false", "-input=false", "-lockfile=readonly"], ["validate"]):
        process = terraform(environment, *arguments)
        if process.returncode:
            raise RuntimeError(f"{environment}: terraform {arguments[0]} failed\n{process.stdout}{process.stderr}")


def run(environment):
    """Return the result of the tests, their messages and the planned changes of each step."""
    process = terraform(environment, "test", "-json", "-verbose")
    plans, messages, status = {}, [], "no result"
    for line in process.stdout.splitlines():
        event = json.loads(line)
        if event["type"] == "test_plan":
            plans[event["@testrun"]] = event["test_plan"]["resource_changes"]
        elif event["type"] == "test_run" and "status" in event["test_run"]:
            messages.append(f"{environment} {event['test_run']['run']}: {event['test_run']['status']}")
        elif event["type"] == "diagnostic":
            messages.append(f"{event['diagnostic']['summary']} {event['diagnostic'].get('detail', '')}")
        elif event["type"] == "test_summary":
            status = event["test_summary"]["status"]
    return status, messages + [process.stderr], plans


def changed(plan):
    return {change["address"]: change["change"]["actions"] for change in plan
            if change["change"]["actions"] not in (["no-op"], ["read"])}


def public_rules(plan):
    return [change["address"] for change in plan
            if change["type"] == "aws_vpc_security_group_ingress_rule"
            and ((change["change"]["after"] or {}).get("cidr_ipv4") or (change["change"]["after"] or {}).get("cidr_ipv6"))]


class PlanTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        for environment in ("qa", "production"):
            prepare(environment)
        with ThreadPoolExecutor() as pool:
            cls.qa, cls.production = pool.map(run, ("qa", "production"))

    def test_assertions_of_both_environments(self):
        for status, messages, _ in (self.qa, self.production):
            print("\n".join(messages))
            self.assertEqual(status, "pass")

    def test_a_new_digest_changes_one_service(self):
        # A simulated provider does not know that AWS replaces a task definition and updates its service.
        self.assertEqual(changed(self.qa[2]["one_new_digest"]),
                         {'aws_ecs_task_definition.service["catalog"]': ["update"]})

    def test_production_keeps_every_existing_resource(self):
        plan = self.production[2]["keep_the_server"]
        moved = {change["previous_address"]: change["change"]["actions"] for change in plan if "previous_address" in change}
        self.assertEqual(len(moved), 12)
        self.assertEqual({tuple(actions) for actions in moved.values()}, {("no-op",)})
        self.assertEqual({tuple(actions) for actions in changed(plan).values()}, {("create",)})

    def test_qa_has_no_port_open_to_an_address_range(self):
        self.assertEqual(public_rules(self.qa[2]["qa"]), [])
        # The same check finds the two rules that production still has, so it does look at every module.
        self.assertEqual(len(public_rules(self.qa[2]["production"])), 2)


if __name__ == "__main__":
    unittest.main(verbosity=2)
