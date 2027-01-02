"""Check that an account can hold an environment. Every call only reads.

  python preflight.py --environment qa

FAIL must be solved before the first apply. WARN means that Academy did not let the script check it.
"""
import argparse

from common import Failure, connect, main, settings

AMAZON_LINUX = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
# Eight tasks run at the same time. Initializations and services never overlap.
SERVICES = 8


def checks(config, session):
    ec2, iam, rds = (session.client(name) for name in ("ec2", "iam", "rds"))
    quotas, server = session.client("service-quotas"), config["server"]
    vcpus = SERVICES * config["task"]["cpu"] / 1024

    def lab_role():
        iam.get_role(RoleName="LabRole")
        return "LabRole exists"

    def instance_profile():
        roles = iam.get_instance_profile(InstanceProfileName="LabInstanceProfile")["InstanceProfile"]["Roles"]
        need([role["RoleName"] for role in roles] == ["LabRole"], "LabInstanceProfile does not use LabRole")
        return "LabInstanceProfile uses LabRole"

    def key_pair():
        ec2.describe_key_pairs(KeyNames=["vockey"])
        return "the key pair vockey exists"

    def image():
        found = ec2.describe_images(ImageIds=[server["ami_id"]])["Images"]
        need(found and found[0]["State"] == "available" and found[0]["Architecture"] == "x86_64",
             f"{server['ami_id']} is not available. The latest one is {latest_image()}. Change ami_id in settings.json "
             "only before the first apply, because another image replaces the server")
        return f"{found[0]['Name']} is available"

    def latest_image():
        return session.client("ssm").get_parameter(Name=AMAZON_LINUX)["Parameter"]["Value"]

    def zones():
        found = ec2.describe_availability_zones(ZoneIds=config["zone_ids"])["AvailabilityZones"]
        need(len(found) == 2 and all(zone["State"] == "available" for zone in found), "a zone is not available")
        return "zones " + ", ".join(f"{zone['ZoneId']} ({zone['ZoneName']})" for zone in found)

    def instance_type():
        zone = server.get("zone_id") or config["zone_ids"][0]
        offers = ec2.describe_instance_type_offerings(LocationType="availability-zone-id", Filters=[
            {"Name": "instance-type", "Values": [server["instance_type"]]}, {"Name": "location", "Values": [zone]},
        ])["InstanceTypeOfferings"]
        need(offers, f"{server['instance_type']} is not offered in {zone}")
        return f"{server['instance_type']} is offered in {zone}"

    def database_class():
        zone = ec2.describe_availability_zones(ZoneIds=config["zone_ids"][:1])["AvailabilityZones"][0]["ZoneName"]
        name, found = config["database"]["instance_class"], False
        for page in rds.get_paginator("describe_orderable_db_instance_options").paginate(
                Engine="postgres", DBInstanceClass=name, Vpc=True):
            found |= any(option["EngineVersion"].startswith("17.") and option["StorageType"] == "gp2"
                         and zone in [place["Name"] for place in option["AvailabilityZones"]]
                         for option in page["OrderableDBInstanceOptions"])
        need(found, f"{name} with PostgreSQL 17 is not offered in {zone}")
        return f"{name} with PostgreSQL 17 is offered in {zone}"

    def quota(service, code):
        try:
            found = quotas.get_service_quota(ServiceCode=service, QuotaCode=code)
        except quotas.exceptions.NoSuchResourceException:
            # An account that never had its own value uses the default one.
            found = quotas.get_aws_default_service_quota(ServiceCode=service, QuotaCode=code)
        return found["Quota"]["Value"]

    def fargate_quota():
        value = quota("fargate", "L-3032A538")
        need(value >= vcpus, f"Fargate allows {value:g} vCPU and the services need {vcpus:g}")
        return f"Fargate allows {value:g} vCPU and the services need {vcpus:g}"

    def database_quota():
        value, used = quota("rds", "L-7B6409FD"), 0
        for page in rds.get_paginator("describe_db_instances").paginate():
            used += sum(not item["DBInstanceIdentifier"].startswith(f"stockflow-{config['environment']}-") for item in page["DBInstances"])
        need(value - used >= SERVICES, f"RDS allows {value:g} databases, {used} are in use and the services need {SERVICES}")
        return f"RDS allows {value:g} databases and the services need {SERVICES}"

    def address_quota():
        value = quota("ec2", "L-0263D0A3")
        used = [address for address in ec2.describe_addresses()["Addresses"]
                if {"Key": "Name", "Value": f"stockflow-{config['environment']}-eip"} not in address.get("Tags", [])]
        need(value > len(used), f"the {value:g} Elastic IP addresses are in use")
        return f"Elastic IP: {len(used)} other addresses in use of {value:g}"

    return [lab_role, instance_profile, key_pair, image, zones, instance_type, database_class,
            fargate_quota, database_quota, address_quota]


def need(condition, message):
    if not condition:
        raise Failure(message)


def check(action):
    try:
        return "PASS", action()
    except Failure as failure:
        return "FAIL", str(failure)
    except Exception as error:
        code = getattr(error, "response", {}).get("Error", {}).get("Code")
        if not code:
            raise
        unknown = any(word in code for word in ("AccessDenied", "Unauthorized", "NoSuchResource"))
        return ("WARN" if unknown else "FAIL"), f"{action.__name__.replace('_', ' ')}: {code}"


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--environment", required=True, choices=["qa", "production"])
    config = settings(parser.parse_args().environment)
    session = connect(config)
    print(f"PASS account {config['account_id']} in {config['region']}")
    results = [check(action) for action in checks(config, session)]
    for result, message in results:
        print(result, message)
    failed = sum(result == "FAIL" for result, _ in results)
    need(not failed, f"{failed} checks failed.")
    print("The account is ready.")


if __name__ == "__main__":
    main(run)
