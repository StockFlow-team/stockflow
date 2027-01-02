"""Pause and resume with a simulated environment whose resources need time to change."""
import contextlib
import io
import unittest
from unittest import mock

import support  # noqa: F401
import power


class Aws:
    """One service, two databases and the server. Every look at them lets a change advance."""

    def __init__(self):
        self.running = self.desired = 1
        self.databases = {"stockflow-qa-product-catalog": "backing-up", "stockflow-qa-alert-management": "available", "another": "available"}
        self.server, self.calls = "running", []

    def client(self, _):
        return self

    def get_paginator(self, operation):
        def paginate(**_):
            if operation == "list_services":
                return [{"serviceArns": ["product-catalog"]}]
            found = dict(self.databases)
            following = {"backing-up": "available", "stopping": "stopped", "starting": "available"}
            self.databases = {name: following.get(state, state) for name, state in found.items()}
            return [{"DBInstances": [{"DBInstanceIdentifier": name, "DBInstanceStatus": state} for name, state in found.items()]}]
        return mock.Mock(paginate=paginate)

    def describe_services(self, cluster, services):
        answer = {"serviceName": services[0], "runningCount": self.running, "desiredCount": self.desired}
        self.running = self.desired
        return {"services": [answer]}

    def describe_instances(self, Filters):
        answer = self.server
        self.server = {"stopping": "stopped", "pending": "running"}.get(answer, answer)
        return {"Reservations": [{"Instances": [{"InstanceId": "i-1", "State": {"Name": answer}}]}]}

    def update_service(self, cluster, service, desiredCount):
        self.calls.append(f"scale {desiredCount}")
        self.desired = desiredCount

    def stop_db_instance(self, DBInstanceIdentifier):
        assert self.databases[DBInstanceIdentifier] == "available"
        self.calls.append("stop database")
        self.databases[DBInstanceIdentifier] = "stopping"

    def start_db_instance(self, DBInstanceIdentifier):
        assert self.databases[DBInstanceIdentifier] == "stopped"
        self.calls.append("start database")
        self.databases[DBInstanceIdentifier] = "starting"

    def stop_instances(self, InstanceIds):
        self.calls.append("stop server")
        self.server = "stopping"

    def start_instances(self, InstanceIds):
        self.calls.append("start server")
        self.server = "pending"


class PowerTest(unittest.TestCase):
    def setUp(self):
        self.aws = Aws()
        self.environment = power.Environment({"environment": "qa"}, self.aws)
        patcher = mock.patch("power.time.sleep")
        patcher.start()
        self.addCleanup(patcher.stop)

    def run_quietly(self, action):
        self.aws.calls.clear()
        with contextlib.redirect_stdout(io.StringIO()):
            action(self.environment)
        return self.aws.calls

    def test_pause_and_resume_in_order_and_twice(self):
        self.assertEqual(self.run_quietly(power.pause), ["scale 0", "stop database", "stop database", "stop server"])
        self.assertEqual(self.run_quietly(power.pause), [])
        self.assertEqual(self.run_quietly(power.resume), ["start server", "start database", "start database", "scale 1"])
        self.assertEqual(self.run_quietly(power.resume), [])
        self.assertEqual(self.aws.databases["another"], "available")

    def test_resume_right_after_a_pause_waits_for_it(self):
        self.run_quietly(power.pause)
        self.aws.databases["stockflow-qa-alert-management"] = self.aws.server = "stopping"
        self.assertEqual(self.run_quietly(power.resume), ["start server", "start database", "start database", "scale 1"])


if __name__ == "__main__":
    unittest.main()
