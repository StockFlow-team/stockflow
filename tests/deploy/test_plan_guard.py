import unittest
from unittest import mock

import support  # noqa: F401
import plan_guard
from common import Failure


def change(address, *actions, **extra):
    return {"address": address, "type": address.split(".")[-2].split("[")[0], "change": {"actions": list(actions), **extra.pop("change", {})}, **extra}


class PlanGuardTest(unittest.TestCase):
    def review(self, *changes, **plan):
        lines, lost = plan_guard.review({"resource_changes": changes, **plan})
        return "\n".join(lines), lost

    def test_a_normal_deployment_passes(self):
        text, lost = self.review(
            change("module.platform.aws_ecs_task_definition.catalog", "create", "delete", change={"replace_paths": [["container_definitions"]]}),
            change("module.platform.aws_ecs_service.catalog", "update"),
            change("module.platform.aws_db_instance.catalog", "no-op"),
            change("module.platform.data.aws_network_interface.static", "read"))
        self.assertEqual(lost, [])
        self.assertIn("REPLACE  module.platform.aws_ecs_task_definition.catalog because of container_definitions", text)
        self.assertIn("1 REPLACE, 1 update", text)
        self.assertNotIn("aws_db_instance", text)

    def test_losing_data_fails(self):
        for address in ("aws_db_instance.a", "aws_secretsmanager_secret.a", "aws_s3_bucket.a", "aws_ecr_repository.a",
                        "module.platform.module.compute.aws_instance.this", "aws_ebs_volume.a"):
            for actions in (("delete",), ("delete", "create"), ("create", "delete"), ("forget",), ("create", "forget")):
                with self.subTest(address=address, actions=actions):
                    self.assertEqual(len(self.review(change(address, *actions))[1]), 1)
            for actions in (("create",), ("update",), ("no-op",)):
                self.assertEqual(self.review(change(address, *actions))[1], [])

    def test_values_never_appear(self):
        text, _ = self.review(change("aws_db_instance.a", "update", change={"before": {"password": "hidden"}, "after": {"password": "secret"}}))
        self.assertNotIn("hidden", text)
        self.assertNotIn("secret", text)

    def test_moved_resources_and_missing_images_are_explained(self):
        text, lost = self.review(change("module.platform.aws_instance.this", "no-op", previous_address="aws_instance.this"),
                                 change("aws_ecs_service.catalog", "delete"))
        self.assertEqual(lost, [])
        self.assertIn("1 resources only change their address", text)
        self.assertIn("images.auto.tfvars.json", text)

    def test_an_incomplete_plan_fails(self):
        for plan in ({"errored": True}, {"complete": False}):
            with self.assertRaises(Failure):
                self.review(**plan)
        self.assertIn("No changes.", self.review()[0])

    def test_the_command_fails_with_a_clear_message(self):
        plan = '{"resource_changes": [{"address": "aws_db_instance.a", "type": "aws_db_instance", "change": {"actions": ["delete"]}}]}'
        with mock.patch("sys.argv", ["plan_guard.py", "--environment", "qa", "qa.tfplan"]), \
                mock.patch.object(plan_guard, "command", return_value=plan), mock.patch("builtins.print"), \
                self.assertRaisesRegex(Failure, "database aws_db_instance.a"):
            plan_guard.run()


if __name__ == "__main__":
    unittest.main()
