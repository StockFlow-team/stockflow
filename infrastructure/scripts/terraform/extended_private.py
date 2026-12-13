"""Initialize QA Identity or Expiration with one private Fargate task. No secrets in Terraform."""
import base64
import datetime as dt
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import sys
import time
import urllib.request

import boto3
from botocore.exceptions import ClientError
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID

ACCOUNT = "020096734544"
PROFILE = "stockflow-qa"
REGION = "us-east-1"
CLUSTER = "stockflow-qa-cluster"
SERVICE = os.environ["QA_SERVICE"]
PORT = {"identity": 8083, "expiration": 8084}[SERVICE]
HOSTNAME = f"{SERVICE}.qa.stockflow.internal"
DATABASE = f"stockflow_{SERVICE}"
PREFIX = f"stockflow/qa/{SERVICE}/"
SUBNET = os.environ["QA_SUBNET"]
ROLE = f"arn:aws:iam::{ACCOUNT}:role/LabRole"
REPOSITORY = f"{ACCOUNT}.dkr.ecr.{REGION}.amazonaws.com/stockflow/{SERVICE}-management"
FAMILY = f"stockflow-qa-{SERVICE}-management"
DB_GROUP = os.environ["QA_DB_SG"]
TASK_GROUP = os.environ["QA_TASK_SG"]
DIGEST = os.environ["QA_APPROVED_DIGEST"]
PEM = serialization.Encoding.PEM


class BootstrapError(Exception):
    """Only fixed diagnostic messages may be printed."""


def require(ok, reason):
    if not ok:
        raise BootstrapError(reason)


def tls_material():
    now = dt.datetime.now(dt.timezone.utc)
    ca_key = ec.generate_private_key(ec.SECP256R1())
    server_key = ec.generate_private_key(ec.SECP256R1())

    def issue(name, key, is_ca):
        cert = (x509.CertificateBuilder()
                .subject_name(x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, name)]))
                .issuer_name(x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "StockFlow QA")]))
                .public_key(key.public_key())
                .serial_number(x509.random_serial_number())
                .not_valid_before(now - dt.timedelta(minutes=5))
                .not_valid_after(now + dt.timedelta(days=90))
                .add_extension(x509.SubjectKeyIdentifier.from_public_key(key.public_key()), False)
                .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(ca_key.public_key()), False)
                .add_extension(x509.KeyUsage(
                    digital_signature=not is_ca, content_commitment=False, key_encipherment=False,
                    data_encipherment=False, key_agreement=False, key_cert_sign=is_ca,
                    crl_sign=is_ca, encipher_only=False, decipher_only=False), True)
                .add_extension(x509.BasicConstraints(ca=is_ca, path_length=0 if is_ca else None), True))
        if not is_ca:
            cert = cert.add_extension(x509.SubjectAlternativeName([x509.DNSName(name)]), False)
            cert = cert.add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]), False)
        return cert.sign(ca_key, hashes.SHA256()).public_bytes(PEM).decode()

    url = "https://truststore.pki.rds.amazonaws.com/us-east-1/us-east-1-bundle.pem"
    with urllib.request.urlopen(url, timeout=15) as response:
        require(response.url == url, "Unexpected RDS trust source")
        roots = response.read()
    require(x509.load_pem_x509_certificates(roots), "Missing RDS CA")
    return json.dumps({
        "ca": issue("StockFlow QA", ca_key, True),
        "certificate": issue(HOSTNAME, server_key, False),
        "privateKey": server_key.private_bytes(
            PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()
        ).decode(),
        "rdsCa": roots.decode("ascii"),
    })


def initialize_secret(store, key, expected_arn, generate):
    meta = store.describe_secret(SecretId=PREFIX + key)
    require(meta["Name"] == PREFIX + key and meta["ARN"] == expected_arn, "Wrong secret")
    tags = {t["Key"]: t["Value"] for t in meta.get("Tags", [])}
    require(tags.get("Environment") == "qa" and tags.get("Service") == f"{SERVICE}-management"
            and tags.get("Ticket") == "STF-41",
            "Secret ownership mismatch")
    if not meta.get("VersionIdsToStages"):
        store.put_secret_value(SecretId=meta["ARN"], SecretString=generate())
    else:
        require(any("AWSCURRENT" in stages for stages in meta["VersionIdsToStages"].values()),
                "QA secret has no current version")


def database_secret():
    # PostgreSQL accepts a SCRAM verifier in CREATE ROLE. No plaintext credential in SQL.
    password = secrets.token_urlsafe(36)
    salt = secrets.token_bytes(16)
    salted = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, 4096)
    stored = hashlib.sha256(hmac.digest(salted, b"Client Key", "sha256")).digest()
    server = hmac.digest(salted, b"Server Key", "sha256")
    salt64, stored64, server64 = (base64.b64encode(v).decode() for v in (salt, stored, server))
    return json.dumps({"password": password,
                       "verifier": f"SCRAM-SHA-256$4096:{salt64}${stored64}:{server64}"})


# Both JVMs bind exclusively to loopback in the one-off task. The normal service
# starts unchanged, without the owner password or the bootstrap SQL.
GRANTS = {
    "identity": "GRANT SELECT, INSERT ON public.users, public.tenant_memberships TO stockflow_identity_app;",
    "expiration": ("GRANT SELECT, INSERT, UPDATE ON public.product_batches, public.expiration_settings "
                   "TO stockflow_expiration_app;"),
}
INITIALIZE = (r"""
set -eu
umask 077
cd /app/runtime
export SERVER_ADDRESS=127.0.0.1
export SPRING_PROFILES_ACTIVE=qa JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=55
trap 'rm -f bootstrap.sql; if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || :; fi' EXIT
pid=
ready() {
    for i in $(seq 1 90); do
        kill -0 "$pid" || return 1
        if curl -fsS --max-time 4 --cacert @service@.pem \
            --resolve @service@.qa.stockflow.internal:@port@:127.0.0.1 \
            https://@service@.qa.stockflow.internal:@port@/actuator/health/readiness \
            2>/dev/null | grep -q '"status":"UP"'; then
            kill -TERM "$pid"
            wait "$pid" || [ "$?" -eq 143 ]
            pid=
            return 0
        fi
        sleep 2
    done
    return 1
}

# One transaction. Re-entry cannot change a password or grant elevated privileges.
for verifier in "$APP_VERIFIER" "$FLYWAY_VERIFIER"; do
    printf '%s' "$verifier" | grep -Eq '^SCRAM-SHA-256\$4096:[A-Za-z0-9+/=]+\$[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$' || exit 10
done
cat > bootstrap.sql <<SQL
DO \$provision\$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname IN ('stockflow_@service@_app','stockflow_@service@_migrator')
             AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR NOT rolcanlogin)) THEN
    RAISE EXCEPTION 'Unexpected QA role';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='stockflow_@service@_app') THEN
    CREATE ROLE stockflow_@service@_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '$APP_VERIFIER';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='stockflow_@service@_migrator') THEN
    CREATE ROLE stockflow_@service@_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '$FLYWAY_VERIFIER';
  END IF;
  REVOKE ALL ON DATABASE stockflow_@service@ FROM PUBLIC;
  GRANT CONNECT ON DATABASE stockflow_@service@ TO stockflow_@service@_app, stockflow_@service@_migrator;
  REVOKE CREATE ON SCHEMA public FROM PUBLIC;
  GRANT USAGE, CREATE ON SCHEMA public TO stockflow_@service@_migrator;
  GRANT USAGE ON SCHEMA public TO stockflow_@service@_app;
END;
\$provision\$@@
SQL
unset verifier APP_VERIFIER FLYWAY_VERIFIER
SPRING_DATASOURCE_USERNAME=stockflow_@service@_admin SPRING_FLYWAY_ENABLED=false \
    SPRING_SQL_INIT_MODE=always SPRING_SQL_INIT_SEPARATOR=@@ \
    SPRING_SQL_INIT_SCHEMALOCATIONS=file:/app/runtime/bootstrap.sql \
    /usr/local/bin/start-@service@ >/dev/null 2>&1 &
pid=$!
unset SPRING_DATASOURCE_PASSWORD
ready || exit 11
rm -f bootstrap.sql

mkdir callbacks
printf '%s\n' '@grants@' > callbacks/afterMigrate__@service@_grants.sql
SPRING_FLYWAY_LOCATIONS=classpath:db/migration,filesystem:/app/runtime/callbacks \
    /usr/local/bin/start-@service@ >/dev/null 2>&1 &
pid=$!
ready || exit 12
""".replace("@service@", SERVICE).replace("@port@", str(PORT)).replace("@grants@", GRANTS[SERVICE]))


def endpoint_denied_before_start(task, revision, refs):
    # The endpoint can still enforce its old policy just after ModifyVpcEndpoint.
    # Never repeat SQL or Flyway, even if a running task exits unsuccessfully.
    containers = task.get("containers", [])
    reason = task.get("stoppedReason") or ""
    return (
        task.get("taskDefinitionArn") == revision and task.get("lastStatus") == "STOPPED"
        and task.get("stopCode") == "TaskFailedToStart" and not task.get("startedAt")
        and len(containers) == 1 and containers[0].get("exitCode") is None
        and reason.startswith("ResourceInitializationError:")
        and "AccessDeniedException" in reason
        and "no VPC endpoint policy allows the secretsmanager:GetSecretValue action" in reason
        and any(":".join(ref.split(":")[:7]) in reason for ref in refs.values())
    )


def run_initializer(session, host, refs):
    ecs = session.client("ecs")
    name = FAMILY + "-init"
    tags = [{"key": "Environment", "value": "qa"}, {"key": "Ticket", "value": "STF-41"},
            {"key": "Service", "value": f"{SERVICE}-management"}]
    spec = {
        "name": f"{SERVICE}-init", "image": f"{REPOSITORY}@{DIGEST}", "user": "10001:10001",
        "essential": True, "readonlyRootFilesystem": True,
        "linuxParameters": {"capabilities": {"drop": ["ALL"]}},
        "entryPoint": ["/bin/sh", "-c"], "command": [INITIALIZE],
        "mountPoints": [{"sourceVolume": "runtime", "containerPath": "/app/runtime"}],
        "environment": [{"name": f"{SERVICE.upper()}_DB_HOST", "value": host}],
        "secrets": [{"name": k, "valueFrom": v} for k, v in refs.items()],
    }
    definition = ecs.register_task_definition(
        family=name, executionRoleArn=ROLE, networkMode="awsvpc",
        requiresCompatibilities=["FARGATE"], cpu="512", memory="1024",
        runtimePlatform={"operatingSystemFamily": "LINUX", "cpuArchitecture": "X86_64"},
        volumes=[{"name": "runtime"}], containerDefinitions=[spec], tags=tags
    )["taskDefinition"]
    revision = definition["taskDefinitionArn"]
    print("One-off revision", revision, flush=True)
    task_arn = None
    stopped = False
    try:
        require(not definition.get("taskRoleArn") and definition["executionRoleArn"] == ROLE,
                "Role mismatch")
        for delay in (0, 30, 90):
            if delay:
                print(f"Secrets Manager endpoint denied GetSecretValue before startup. "
                      f"Waiting {delay}s for policy propagation.", flush=True)
                time.sleep(delay)
            task_arn, stopped = None, False
            result = ecs.run_task(
                cluster=CLUSTER, taskDefinition=revision, launchType="FARGATE", platformVersion="1.4.0",
                count=1, enableExecuteCommand=False, tags=tags,
                networkConfiguration={"awsvpcConfiguration": {
                    "subnets": [SUBNET], "securityGroups": [TASK_GROUP], "assignPublicIp": "DISABLED"
                }})
            if result["tasks"]:
                task_arn = result["tasks"][0]["taskArn"]
            require(not result["failures"] and task_arn, "RunTask failed")
            print("One-off task", task_arn, flush=True)
            ecs.get_waiter("tasks_stopped").wait(
                cluster=CLUSTER, tasks=[task_arn], WaiterConfig={"Delay": 5, "MaxAttempts": 108})
            task = ecs.describe_tasks(cluster=CLUSTER, tasks=[task_arn])["tasks"][0]
            stopped = task["lastStatus"] == "STOPPED"
            if not endpoint_denied_before_start(task, revision, refs):
                break
        else:
            raise BootstrapError("Secrets Manager endpoint still denies GetSecretValue before startup")
        container, = task["containers"]
        code = container.get("exitCode")
        print(SERVICE, "initializer", task.get("stopCode"), "exit", code, flush=True)
        if code in (10, 11, 12):
            raise BootstrapError({10: "Invalid database verifier", 11: "Database role initialization failed",
                                  12: "Flyway, QA grants or readiness failed"}[code])
        require(stopped and task["taskDefinitionArn"] == revision and
                container.get("imageDigest") == DIGEST and container.get("exitCode") == 0,
                "One-off task failed")
    finally:
        try:
            if task_arn and not stopped:
                ecs.stop_task(cluster=CLUSTER, task=task_arn, reason="QA initialization interrupted")
        finally:
            ecs.deregister_task_definition(taskDefinition=revision)
            deletion = ecs.delete_task_definitions(taskDefinitions=[revision])
            require(not deletion.get("failures"), "Initializer revision cleanup failed")


def checked_references():
    refs = json.loads(os.environ["QA_SECRET_REFS"])
    key = SERVICE.upper()
    selectors = {
        f"{key}_DB_PASSWORD": (f"{SERVICE}/app", "password"),
        f"{key}_MIGRATION_PASSWORD": (f"{SERVICE}/flyway", "password"),
        f"{key}_TLS_CERTIFICATE": (f"{SERVICE}/tls", "certificate"),
        f"{key}_TLS_KEY": (f"{SERVICE}/tls", "privateKey"),
        f"{key}_TLS_CA": (f"{SERVICE}/tls", "ca"),
        f"{key}_RDS_CA": (f"{SERVICE}/tls", "rdsCa"),
        f"{key}_QA_JWT_KEY": ("catalog/jwt", ""),
    }
    if SERVICE == "expiration":
        selectors["CATALOG_TLS_CA"] = ("catalog/tls", "ca")
    require(set(refs) == set(selectors), "Unexpected QA secret mapping")
    prefix = f"arn:aws:secretsmanager:{REGION}:{ACCOUNT}:secret:stockflow/qa/"
    arns = {}
    for env, (name, field) in selectors.items():
        selector = f":{field}::" if field else ""
        arn = refs[env].removesuffix(selector)
        require(refs[env] == arn + selector and
                re.fullmatch(re.escape(prefix + name) + r"-[A-Za-z0-9]{6}", arn) and
                arns.setdefault(name, arn) == arn, "Wrong secret ARN or JSON selector")
    return refs, arns


def main():
    safe_env = {"AWS_PROFILE": PROFILE, "AWS_REGION": REGION, "AWS_DEFAULT_REGION": REGION}
    require(all(safe_env.get(k) == v for k, v in os.environ.items() if k.startswith("AWS_")),
            "Unexpected AWS profile, region or credential override")
    require(hashlib.sha256(Path(__file__).read_bytes()).hexdigest() ==
            os.environ["QA_SCRIPT_SHA256"].lower(), "Initializer checksum mismatch")
    require(re.fullmatch(r"sha256:[a-f0-9]{64}", DIGEST), "Invalid executable digest")
    require(SUBNET == "subnet-0944725740351a415" and os.environ["QA_VPC"] == "vpc-0a41356475cb51d62"
            and TASK_GROUP != DB_GROUP and all(re.fullmatch(r"sg-[0-9a-f]{17}", group)
                                              for group in (TASK_GROUP, DB_GROUP)), "QA foundation mismatch")
    refs, arns = checked_references()
    session = boto3.Session(profile_name=PROFILE, region_name=REGION)
    who = session.client("sts").get_caller_identity()
    require(who["Account"] == ACCOUNT and who["Arn"].startswith(
        f"arn:aws:sts::{ACCOUNT}:assumed-role/voclabs/"), "Unexpected QA operator")
    db = session.client("rds").describe_db_instances(DBInstanceIdentifier=FAMILY)["DBInstances"][0]
    require(db["DbiResourceId"] == os.environ["QA_DB_ID"] and db["DBName"] == DATABASE and
            db["Engine"] == "postgres" and db["EngineVersion"].startswith("17.") and
            db["StorageEncrypted"] and not db["PubliclyAccessible"] and db["DeletionProtection"] and
            db["StorageType"] == "gp2" and db["AllocatedStorage"] == 20 and not db["MonitoringInterval"] and
            db["MasterUsername"] == f"{DATABASE}_admin" and db["DBInstanceStatus"] == "available" and
            db["DBSubnetGroup"]["VpcId"] == os.environ["QA_VPC"] and
            [s["VpcSecurityGroupId"] for s in db["VpcSecurityGroups"]] == [DB_GROUP],
            "Unexpected QA database or database not ready")
    host = db["Endpoint"]["Address"]
    require(host.endswith(".us-east-1.rds.amazonaws.com") and db["Endpoint"]["Port"] == 5432,
            "Unexpected QA PostgreSQL endpoint")
    owner = db["MasterUserSecret"]["SecretArn"]
    require(owner.startswith(f"arn:aws:secretsmanager:{REGION}:{ACCOUNT}:secret:rds!db-"),
            "Unexpected QA RDS owner secret")
    task_group, = session.client("ec2").describe_security_groups(GroupIds=[TASK_GROUP])["SecurityGroups"]
    require(task_group["VpcId"] == os.environ["QA_VPC"] and task_group["GroupName"] == FAMILY,
            "Unexpected task security group")
    store = session.client("secretsmanager")
    for key in ("app", "flyway", "tls"):
        initialize_secret(store, key, arns[f"{SERVICE}/{key}"],
                          tls_material if key == "tls" else database_secret)
    # Only the private initializer receives the owner reference and SCRAM verifiers.
    refs.update({
        "SPRING_DATASOURCE_PASSWORD": owner + ":password::",
        "APP_VERIFIER": arns[f"{SERVICE}/app"] + ":verifier::",
        "FLYWAY_VERIFIER": arns[f"{SERVICE}/flyway"] + ":verifier::",
    })
    run_initializer(session, host, refs)
    print(SERVICE, "PostgreSQL roles, Flyway and grants initialized over TLS.")


if __name__ == "__main__":
    try:
        main()
    except BootstrapError as exc:
        print(SERVICE, "initialization:", str(exc), file=sys.stderr)
        sys.exit(1)
    except ClientError as exc:
        print("AWS operation failed:", exc.operation_name, exc.response["Error"]["Code"],
              exc.response["ResponseMetadata"]["RequestId"], file=sys.stderr)
        sys.exit(1)
    except Exception as exc:
        # Never serialize arbitrary exception messages, environment variables or SQL.
        print(SERVICE, "initialization failed:", type(exc).__name__, file=sys.stderr)
        sys.exit(1)
