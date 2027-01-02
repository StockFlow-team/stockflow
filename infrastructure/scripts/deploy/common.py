"""Shared by the deployment scripts: the settings of each environment and its verified AWS session."""
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
ENVIRONMENTS = ROOT / "infrastructure/terraform/environments"


class Failure(Exception):
    """A problem to explain in one line, without a stack trace."""


def require(condition, message):
    if not condition:
        raise Failure(message)


def settings(environment):
    return json.loads((ENVIRONMENTS / environment / "settings.json").read_text(encoding="utf-8"))


def prefix(config):
    return f"stockflow-{config['environment']}"


def web_bucket(config):
    return f"{prefix(config)}-web-{config['account_id']}"


def connect(config, profile=None):
    """Return a session of the account of this environment. Credentials come from AWS_PROFILE or the environment."""
    import boto3
    session = boto3.Session(profile_name=profile, region_name=config["region"])
    account = session.client("sts").get_caller_identity()["Account"]
    require(account == config["account_id"],
            f"The credentials belong to another account. {config['environment']} is {config['account_id']}.")
    return session


def command(*arguments, **options):
    """Run a program and return its output as text."""
    process = subprocess.run([str(argument) for argument in arguments], capture_output=True, **options)
    require(process.returncode == 0,
            f"{arguments[0]} {arguments[1]} failed: {process.stderr.decode('utf-8', 'replace').strip()}")
    return process.stdout.decode("utf-8")


def main(run):
    """Run a script and turn every expected problem into one clear line and exit code 1."""
    # Lines appear in order next to those of Terraform, and a Windows console accepts every character.
    sys.stdout.reconfigure(line_buffering=True, errors="replace")
    try:
        run()
    except Failure as failure:
        print(f"FAILED: {failure}", file=sys.stderr)
        sys.exit(1)
    except KeyboardInterrupt:
        sys.exit(130)
    except ModuleNotFoundError as error:
        print(f"FAILED: Python has no {error.name}. Activate the virtual environment of the runbook.", file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        # botocore is not always installed, so its errors are recognized by name.
        if type(error).__module__.startswith("botocore"):
            print(f"FAILED: AWS: {error}", file=sys.stderr)
            sys.exit(1)
        raise
