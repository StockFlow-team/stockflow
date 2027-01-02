"""Pause QA to save budget, and resume it.

  python power.py pause
  python power.py resume
  python power.py status

A pause stops the services, the databases and the server, and keeps all the data. Terraform ignores
the number of tasks, so a plan does not start them again. Resume before you apply a change.
"""
import argparse
import time

from common import connect, main, prefix, require, settings

MINUTES = 30


class Environment:
    def __init__(self, config, session):
        self.name, self.cluster = prefix(config), f"{prefix(config)}-cluster"
        self.ecs, self.rds, self.ec2 = (session.client(name) for name in ("ecs", "rds", "ec2"))

    def services(self):
        """Return the running and the desired tasks of each service."""
        arns = [arn for page in self.ecs.get_paginator("list_services").paginate(cluster=self.cluster) for arn in page["serviceArns"]]
        found = [service for start in range(0, len(arns), 10)
                 for service in self.ecs.describe_services(cluster=self.cluster, services=arns[start:start + 10])["services"]]
        return {service["serviceName"]: (service["runningCount"], service["desiredCount"]) for service in found}

    def databases(self):
        return {database["DBInstanceIdentifier"]: database["DBInstanceStatus"]
                for page in self.rds.get_paginator("describe_db_instances").paginate() for database in page["DBInstances"]
                if database["DBInstanceIdentifier"].startswith(f"{self.name}-")}

    def server(self):
        found = [instance for reservation in self.ec2.describe_instances(Filters=[
            {"Name": "tag:Name", "Values": [f"{self.name}-server"]},
            {"Name": "instance-state-name", "Values": ["pending", "running", "stopping", "stopped"]},
        ])["Reservations"] for instance in reservation["Instances"]]
        require(len(found) == 1, f"Expected one server of {self.name} and found {len(found)}.")
        return found[0]["InstanceId"], found[0]["State"]["Name"]

    def scale(self, count):
        for name, (_, desired) in self.services().items():
            if desired != count:
                self.ecs.update_service(cluster=self.cluster, service=name, desiredCount=count)

    def status(self):
        services, databases, (_, server) = self.services(), self.databases(), self.server()
        for name, (running, desired) in sorted(services.items()):
            print(f"service  {name:26} {running} of {desired} running")
        for name, state in sorted(databases.items()):
            print(f"database {name.removeprefix(self.name + '-'):26} {state}")
        print(f"server   {'brokers':26} {server}")


def wait(description, done):
    print(f"Waiting until {description}")
    deadline = time.monotonic() + MINUTES * 60
    while not done():
        require(time.monotonic() < deadline, f"It took more than {MINUTES} minutes until {description}. Run the command again.")
        time.sleep(15)


def pause(environment):
    environment.scale(0)
    wait("the services stop", lambda: all(running == 0 for running, _ in environment.services().values()))
    # A database in the middle of a backup or a change can only stop afterwards.
    wait("the databases can stop", lambda: all(state in ("available", "stopping", "stopped") for state in environment.databases().values()))
    for name, state in environment.databases().items():
        if state == "available":
            environment.rds.stop_db_instance(DBInstanceIdentifier=name)
    instance, state = environment.server()
    if state in ("pending", "running"):
        environment.ec2.stop_instances(InstanceIds=[instance])
    wait("the databases stop", lambda: set(environment.databases().values()) <= {"stopped"})
    print("Paused. AWS starts a stopped database again after seven days, and Academy can start the server with a new session.")


def resume(environment):
    instance, state = environment.server()
    if state == "stopping":
        wait("the server finishes stopping", lambda: environment.server()[1] == "stopped")
    if environment.server()[1] == "stopped":
        environment.ec2.start_instances(InstanceIds=[instance])
    wait("the databases finish stopping", lambda: "stopping" not in environment.databases().values())
    for name, state in environment.databases().items():
        if state == "stopped":
            environment.rds.start_db_instance(DBInstanceIdentifier=name)
    wait("the databases and the server start", lambda: set(environment.databases().values()) <= {"available"}
         and environment.server()[1] == "running")
    environment.scale(1)
    wait("the services run", lambda: all(running == 1 for running, _ in environment.services().values()))
    print("Resumed. The load balancer needs about one more minute to accept the services.")


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("action", choices=["pause", "resume", "status"])
    action = parser.parse_args().action
    config = settings("qa")
    environment = Environment(config, connect(config))
    if action != "status":
        (pause if action == "pause" else resume)(environment)
    environment.status()


if __name__ == "__main__":
    main(run)
