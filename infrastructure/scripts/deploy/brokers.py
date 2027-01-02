"""Install the brokers again on the server after a change of their script or Compose file.

  python brokers.py --environment qa

The first boot already installs them, and they start by themselves with the server. Terraform ignores
later versions of the script, so that an edit never replaces the server. This command sends the current
version through Systems Manager. The queues, the topics and the inbox keep their data.
"""
import argparse
import json
import time

from common import ENVIRONMENTS, command, connect, main, require, settings


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--environment", required=True, choices=["qa", "production"])
    options = parser.parse_args()
    client = connect(settings(options.environment)).client("ssm")

    outputs = json.loads(command("terraform", f"-chdir={ENVIRONMENTS / options.environment}", "output", "-json"))
    require("broker_script" in outputs, "Apply Terraform first. Its state has no broker script yet.")
    instance = outputs["instance_id"]["value"]
    sent = client.send_command(
        InstanceIds=[instance], DocumentName="AWS-RunShellScript", Comment="Install the StockFlow brokers",
        # The default shell of this document is sh, and the script needs bash.
        Parameters={"commands": ["cat > /root/brokers.sh <<'END_OF_SCRIPT'", *outputs["broker_script"]["value"].splitlines(),
                                 "END_OF_SCRIPT", "bash /root/brokers.sh"],
                    "executionTimeout": ["1200"]})["Command"]["CommandId"]
    print(f"Installing on {instance}. This can take some minutes.")
    deadline = time.monotonic() + 1260
    while True:
        time.sleep(5)
        found = client.list_command_invocations(CommandId=sent, Details=True)["CommandInvocations"]
        if found and found[0]["Status"] not in ("Pending", "InProgress", "Delayed"):
            break
        require(time.monotonic() < deadline, "The server did not answer. Is it running?")
    output = found[0]["CommandPlugins"][0]["Output"] if found[0]["CommandPlugins"] else ""
    print("\n".join(output.splitlines()[-15:]))
    require(found[0]["Status"] == "Success", f"The installation ended as {found[0]['Status']}.")


if __name__ == "__main__":
    main(run)
