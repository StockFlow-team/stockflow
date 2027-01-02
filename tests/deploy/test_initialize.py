"""Secrets and the one-off task with a simulated AWS. check_databases.py runs the SQL itself."""
import base64
import contextlib
import hashlib
import hmac
import io
import json
import os
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import types
import unittest
from pathlib import Path

import support  # noqa: F401
import initialize
from common import Failure

SPEC = {
    "environment": "qa", "service": "alert", "name": "alert-management", "port": 8086, "host": "alert.qa.stockflow.internal",
    "image": "registry/alert@sha256:1", "cluster": "cluster", "execution_role": "role", "subnet": "subnet", "security_group": "sg",
    "tables": {"alerts": "SELECT, INSERT, UPDATE"}, "owner_secret": "arn:owner", "app_secret": "arn:app", "flyway_secret": "arn:flyway",
    "variables": {"SERVER_PORT": "8086", "ALERT_EVENTS_ENABLED": "true"}, "secrets": {"ALERT_DB_PASSWORD": "arn:app:password::"},
}


class Secrets:
    def __init__(self, **values):
        self.values = values

    def describe_secret(self, SecretId):
        return {"VersionIdsToStages": {"1": ["AWSCURRENT"]}} if SecretId in self.values else {}

    def put_secret_value(self, SecretId, SecretString):
        self.values[SecretId] = SecretString


class Ecs:
    def __init__(self, *results):
        self.results, self.started, self.removed = list(results), 0, []

    def register_task_definition(self, **definition):
        self.definition = definition
        return {"taskDefinition": {"taskDefinitionArn": "definition"}}

    def run_task(self, **_):
        self.started += 1
        return {"tasks": [{"taskArn": f"cluster/{self.started}"}], "failures": []}

    def get_waiter(self, _):
        return types.SimpleNamespace(wait=lambda **_: None)

    def describe_tasks(self, **_):
        return {"tasks": [self.results.pop(0)]}

    def deregister_task_definition(self, taskDefinition):
        self.removed.append(taskDefinition)

    def delete_task_definitions(self, taskDefinitions):
        pass


DENIED = {"stopCode": "TaskFailedToStart", "stoppedReason": "ResourceInitializationError: AccessDeniedException", "containers": [{}]}


def stopped(code):
    return {"stopCode": "EssentialContainerExited", "startedAt": 1, "containers": [{"exitCode": code}]}


class InitializeTest(unittest.TestCase):
    def quiet(self, action, *arguments, **options):
        with contextlib.redirect_stdout(io.StringIO()) as output:
            action(*arguments, **options)
        return output.getvalue()

    def database(self, *results):
        ecs = Ecs(*results)
        self.output = self.quiet(initialize.initialize_database, SPEC, types.SimpleNamespace(client=lambda _: ecs), pause=lambda _: None)
        return ecs

    def test_only_empty_secrets_get_a_value(self):
        store = Secrets(used="in use")
        spec = {"region": "us-east-1", "secrets": {
            "alert/app": {"kind": "database", "arn": "used"}, "alert/flyway": {"kind": "database", "arn": "new"},
            "shared/jwt": {"kind": "key", "arn": "jwt"}, "brokers/rabbitmq": {"kind": "password", "arn": "rabbit"}}}
        session = types.SimpleNamespace(client=lambda _: store)
        output = self.quiet(initialize.write_secrets, spec, session)
        self.assertIn("3 generated, 1 already", output)
        self.assertEqual(store.values["used"], "in use")
        self.assertGreaterEqual(len(base64.b64decode(store.values["jwt"], validate=True)), 32)
        first = dict(store.values)
        self.assertIn("0 generated, 4 already", self.quiet(initialize.write_secrets, spec, session))
        self.assertEqual(store.values, first)
        for value in (json.loads(first["new"])["password"], first["jwt"], json.loads(first["rabbit"])["password"]):
            self.assertNotIn(value, output)

    def test_the_verifier_belongs_to_the_password(self):
        secret = initialize.database_password()
        salt, keys = secret["verifier"].removeprefix("SCRAM-SHA-256$4096:").split("$")
        salted = hashlib.pbkdf2_hmac("sha256", secret["password"].encode(), base64.b64decode(salt), 4096)
        stored = hashlib.sha256(hmac.digest(salted, b"Client Key", "sha256")).digest()
        self.assertEqual(keys.split(":")[0], base64.b64encode(stored).decode())

    def test_the_task_has_references_and_no_events(self):
        ecs = self.database(stopped(0))
        container = ecs.definition["containerDefinitions"][0]
        variables = {item["name"]: item["value"] for item in container["environment"]}
        references = {item["name"]: item["valueFrom"] for item in container["secrets"]}
        self.assertEqual(variables["ALERT_EVENTS_ENABLED"], "false")
        self.assertEqual(references["OWNER_PASSWORD"], "arn:owner:password::")
        self.assertEqual(references["APP_VERIFIER"], "arn:app:verifier::")
        self.assertTrue(container["readonlyRootFilesystem"])
        self.assertNotIn("logConfiguration", container)
        self.assertNotIn("taskRoleArn", ecs.definition)
        self.assertEqual(ecs.removed, ["definition"])

    def test_a_task_that_never_started_is_repeated(self):
        ecs = self.database(DENIED, DENIED, stopped(0))
        self.assertEqual(ecs.started, 3)
        with self.assertRaisesRegex(Failure, "never started: ResourceInitializationError"):
            self.database(DENIED, DENIED, DENIED, DENIED)

    def test_a_task_that_ran_is_never_repeated(self):
        for code, message in ((11, "roles could not be created"), (12, "a migration"), (137, "exit code 137")):
            ecs = Ecs(stopped(code), stopped(0))
            with self.assertRaisesRegex(Failure, message):
                self.quiet(initialize.initialize_database, SPEC, types.SimpleNamespace(client=lambda _, ecs=ecs: ecs))
            self.assertEqual((ecs.started, ecs.removed), (1, ["definition"]))

    def test_unexpected_privileges_are_rejected(self):
        for tables in ({"alerts": "ALL"}, {"alerts; DROP TABLE x": "SELECT"}, {"alerts": "SELECT; GRANT ALL"}):
            with self.assertRaises(Failure):
                initialize.grants_sql("alert", tables)

    def test_an_unexpected_error_prints_only_its_type(self):
        process = subprocess.run([sys.executable, initialize.__file__, "secrets"], capture_output=True, text=True,
                                 env={**os.environ, "PLATFORM_SPEC": "{}"})
        self.assertEqual((process.returncode, process.stderr.strip()), (1, "FAILED: KeyError"))

    def test_a_certificate_is_trusted_only_for_its_host(self):
        host = "mail.qa.stockflow.internal"
        material = initialize.certificate(host)
        with tempfile.TemporaryDirectory() as directory:
            chain, key = Path(directory, "mail.crt"), Path(directory, "mail.key")
            chain.write_text(material["certificate"])
            key.write_text(material["privateKey"])
            server_context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            server_context.load_cert_chain(chain, key)

            def connects(name, authority):
                client, server = socket.socketpair()

                def serve():
                    with contextlib.suppress(ssl.SSLError, OSError):
                        server_context.wrap_socket(server, server_side=True).close()
                thread = threading.Thread(target=serve)
                thread.start()
                context = ssl.create_default_context(cadata=authority)
                try:
                    context.wrap_socket(client, server_hostname=name).close()
                    return True
                except ssl.SSLCertVerificationError:
                    return False
                finally:
                    client.close()
                    thread.join(5)
                    server.close()

            self.assertTrue(connects(host, material["ca"]))
            self.assertFalse(connects("another.qa.stockflow.internal", material["ca"]))
            self.assertFalse(connects(host, initialize.certificate(host)["ca"]))


if __name__ == "__main__":
    unittest.main()
