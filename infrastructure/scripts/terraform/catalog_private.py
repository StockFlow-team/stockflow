"""QA only. Terraform starts initialization. Run verify once the ECS service is steady."""
import base64
import contextlib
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
HOSTNAME = "catalog.qa.stockflow.internal"
DATABASE = "stockflow_catalog"
PREFIX = "stockflow/qa/catalog/"
SUBNET = "subnet-0944725740351a415"
ROLE = f"arn:aws:iam::{ACCOUNT}:role/LabRole"
REPOSITORY = f"{ACCOUNT}.dkr.ecr.{REGION}.amazonaws.com/stockflow/product-catalog"
FAMILY = "stockflow-qa-product-catalog"
DB_GROUP = "sg-0f69343363118746c"
TASK_GROUP = "sg-0f71c8e496dc2889c"
PEM = serialization.Encoding.PEM


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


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


def secret(store, key, generate=None):
    meta = store.describe_secret(SecretId=PREFIX + key)
    require(meta["Name"] == PREFIX + key and meta["ARN"].startswith(
        f"arn:aws:secretsmanager:{REGION}:{ACCOUNT}:secret:{PREFIX}"), "Wrong secret")
    tags = {t["Key"]: t["Value"] for t in meta.get("Tags", [])}
    require(tags.get("Environment") == "qa" and tags.get("Service") == "product-catalog",
            "Secret ownership mismatch")
    if not meta.get("VersionIdsToStages"):
        require(generate is not None, "Uninitialized secret")
        store.put_secret_value(SecretId=meta["ARN"], SecretString=generate())
    return meta["ARN"]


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


def access_token(encoded):
    def encode(data):
        return base64.urlsafe_b64encode(data).rstrip(b"=")

    def part(obj):
        return encode(json.dumps(obj, separators=(",", ":")).encode())

    now = int(time.time())
    claims = {"iss": "stockflow-qa", "aud": "stockflow-qa", "sub": "catalog-check",
              "tenant_id": "58b321ad-91ed-4dad-87a8-886b54d78d1f", "scope": "catalog.read",
              "iat": now, "exp": now + 300}
    payload = part({"alg": "HS256", "typ": "JWT"}) + b"." + part(claims)
    signature = hmac.digest(base64.b64decode(encoded, validate=True), payload, "sha256")
    return (payload + b"." + encode(signature)).decode()


def verified_task_host(session, digest):
    ecs = session.client("ecs")
    service = ecs.describe_services(cluster=CLUSTER, services=["product-catalog"])["services"][0]
    require(service["status"] == "ACTIVE" and service["desiredCount"] == service["runningCount"] == 1
            and service["pendingCount"] == 0, "Service not steady")
    tasks = ecs.list_tasks(cluster=CLUSTER, serviceName="product-catalog")["taskArns"]
    require(len(tasks) == 1, "Expected a single task")
    task = ecs.describe_tasks(cluster=CLUSTER, tasks=tasks)["tasks"][0]
    require(task["healthStatus"] == "HEALTHY" and task["lastStatus"] == "RUNNING" and
            task["taskDefinitionArn"] == service["taskDefinition"], "Task not healthy")
    image = f"{REPOSITORY}@{digest}"
    container, = task["containers"]
    require(re.fullmatch(r"sha256:[a-f0-9]{64}", digest) and container["imageDigest"] == digest
            and container["image"] == image, "Unexpected task image")
    return container["networkInterfaces"][0]["privateIpv4Address"]


# Both JVMs bind exclusively to loopback in the one-off task. The normal service
# starts unchanged, without the owner password or the bootstrap SQL.
INITIALIZE = r"""
set -eu
umask 077
cd /app/runtime
export SERVER_ADDRESS=127.0.0.1 STOCKFLOW_GRPC_HOST=127.0.0.1
export SPRING_PROFILES_ACTIVE=qa JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=55
trap 'rm -f bootstrap.sql; if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || :; fi' EXIT
pid=
ready() {
    for i in $(seq 1 90); do
        kill -0 "$pid" || return 1
        if curl -fsS --max-time 4 --cacert catalog.pem \
            --resolve catalog.qa.stockflow.internal:8081:127.0.0.1 \
            https://catalog.qa.stockflow.internal:8081/actuator/health/readiness \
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
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname IN ('stockflow_catalog_app','stockflow_catalog_migrator')
             AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR NOT rolcanlogin)) THEN
    RAISE EXCEPTION 'Unexpected QA role';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='stockflow_catalog_app') THEN
    CREATE ROLE stockflow_catalog_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '$APP_VERIFIER';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='stockflow_catalog_migrator') THEN
    CREATE ROLE stockflow_catalog_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '$FLYWAY_VERIFIER';
  END IF;
  REVOKE ALL ON DATABASE stockflow_catalog FROM PUBLIC;
  GRANT CONNECT ON DATABASE stockflow_catalog TO stockflow_catalog_app, stockflow_catalog_migrator;
  REVOKE CREATE ON SCHEMA public FROM PUBLIC;
  GRANT USAGE, CREATE ON SCHEMA public TO stockflow_catalog_migrator;
  GRANT USAGE ON SCHEMA public TO stockflow_catalog_app;
END;
\$provision\$@@
SQL
unset verifier APP_VERIFIER FLYWAY_VERIFIER
SPRING_DATASOURCE_USERNAME=stockflow_catalog_admin SPRING_FLYWAY_ENABLED=false \
    SPRING_SQL_INIT_MODE=always SPRING_SQL_INIT_SEPARATOR=@@ \
    SPRING_SQL_INIT_SCHEMALOCATIONS=file:/app/runtime/bootstrap.sql \
    /usr/local/bin/start-catalog >/dev/null 2>&1 &
pid=$!
unset SPRING_DATASOURCE_PASSWORD
ready || exit 11
rm -f bootstrap.sql

mkdir callbacks
printf '%s\n' 'GRANT SELECT, INSERT, UPDATE ON public.products TO stockflow_catalog_app;' \
    > callbacks/afterMigrate__catalog_grants.sql
SPRING_FLYWAY_LOCATIONS=classpath:db/migration,filesystem:/app/runtime/callbacks \
    /usr/local/bin/start-catalog >/dev/null 2>&1 &
pid=$!
ready || exit 12
"""

VERIFY = r"""
set -eu
umask 077
cd /app/runtime
printf '%s\n' "$CATALOG_TLS_CA" > catalog.pem
get_status() {
    curl --cacert catalog.pem --resolve "catalog.qa.stockflow.internal:8081:$TARGET" \
        --max-time 10 --silent --show-error --output /dev/null --write-out '%{http_code}' \
        "$@" https://catalog.qa.stockflow.internal:8081/api/v1/products
}
[ "$(get_status)" = 401 ] || exit 21
code=$(printf 'Authorization: Bearer %s\n' "$CHECK_TOKEN" | get_status -H @-)
[ "$code" = 200 ] || exit 22
"""


def run_once(session, digest, purpose, command, env, refs):
    ecs = session.client("ecs")
    name = FAMILY + "-" + purpose
    tags = [{"key": "Environment", "value": "qa"}, {"key": "Ticket", "value": "STF-32"},
            {"key": "Service", "value": "product-catalog"}]
    spec = {
        "name": purpose, "image": f"{REPOSITORY}@{digest}", "user": "10001:10001",
        "essential": True, "readonlyRootFilesystem": True,
        "linuxParameters": {"capabilities": {"drop": ["ALL"]}},
        "entryPoint": ["/bin/sh", "-c"], "command": [command],
        "mountPoints": [{"sourceVolume": "runtime", "containerPath": "/app/runtime"}],
        "environment": [{"name": k, "value": v} for k, v in env.items()],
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
        container, = task["containers"]
        print("One-off result", task.get("stopCode"), container.get("exitCode"), flush=True)
        require(stopped and task["taskDefinitionArn"] == revision and
                container.get("imageDigest") == digest and container.get("exitCode") == 0,
                "One-off task failed")
    finally:
        if task_arn and not stopped:
            ecs.stop_task(cluster=CLUSTER, task=task_arn, reason="Bounded QA operation")
        ecs.deregister_task_definition(taskDefinition=revision)
        deletion = ecs.delete_task_definitions(taskDefinitions=[revision])
        require(not deletion.get("failures"), "Revision cleanup failed")


@contextlib.contextmanager
def https_from_probe(session):
    # Only the two tasks in the private catalog group. No CIDR or permanent rule.
    ec2 = session.client("ec2")
    rule = {"IpProtocol": "tcp", "FromPort": 8081, "ToPort": 8081,
            "UserIdGroupPairs": [{"GroupId": TASK_GROUP, "Description": "STF-32 QA API verification"}]}
    with contextlib.ExitStack() as cleanup:
        for direction in ("egress", "ingress"):
            authorize = getattr(ec2, "authorize_security_group_" + direction)
            revoke = getattr(ec2, "revoke_security_group_" + direction)
            rule_id = authorize(GroupId=TASK_GROUP, IpPermissions=[rule])["SecurityGroupRules"][0]["SecurityGroupRuleId"]
            cleanup.callback(revoke, GroupId=TASK_GROUP, SecurityGroupRuleIds=[rule_id])
            print("Temporary QA HTTPS rule", rule_id, flush=True)
        yield


def verify(session, store, digest):
    host = verified_task_host(session, digest)
    jwt = secret(store, "jwt")
    tls = secret(store, "tls")
    # Use a separate staging label, never rotate the service's AWSCURRENT key.
    key = store.get_secret_value(SecretId=jwt, VersionStage="AWSCURRENT")["SecretString"]
    stage = "STF32CHECK-" + secrets.token_hex(8)
    version = store.put_secret_value(SecretId=jwt, VersionStages=[stage],
                                     SecretString=access_token(key))["VersionId"]
    try:
        with https_from_probe(session):
            run_once(session, digest, "verify", VERIFY, {"TARGET": host}, {
                "CATALOG_TLS_CA": tls + ":ca::", "CHECK_TOKEN": jwt + "::" + stage + ":"
            })
    finally:
        store.update_secret_version_stage(SecretId=jwt, VersionStage=stage, RemoveFromVersionId=version)
    require(verified_task_host(session, digest) == host, "Service task changed during check")
    print("ECS ACTIVE 1/1 pending 0, healthy. Private TLS GET returned 401 then 200 with catalog.read.")


def main():
    phase = os.environ["CATALOG_PHASE"]
    require(phase in {"bootstrap", "verify"}, "Unexpected operation")
    require(not any(k.startswith("AWS_") for k in os.environ), "Unexpected AWS overrides")
    require(hashlib.sha256(Path(__file__).read_bytes()).hexdigest() == os.environ["CATALOG_SCRIPT_SHA256"],
            "Unreviewed operation")
    digest = os.environ["CATALOG_APPROVED_DIGEST"]
    require(re.fullmatch(r"sha256:[a-f0-9]{64}", digest), "Invalid release")
    session = boto3.Session(profile_name=PROFILE, region_name=REGION)
    who = session.client("sts").get_caller_identity()
    require(who["Account"] == ACCOUNT and who["Arn"].startswith(
        f"arn:aws:sts::{ACCOUNT}:assumed-role/voclabs/"), "Unexpected identity")
    store = session.client("secretsmanager")
    if phase == "verify":
        verify(session, store, digest)
        return
    require(os.environ["CATALOG_SUBNET"] == SUBNET and os.environ["CATALOG_DB_SG"] == DB_GROUP
            and os.environ["CATALOG_TASK_SG"] == TASK_GROUP, "Foundation changed")
    db = session.client("rds").describe_db_instances(DBInstanceIdentifier=FAMILY)["DBInstances"][0]
    require(db["DbiResourceId"] == os.environ["CATALOG_DB_ID"] and db["DBName"] == DATABASE and
            db["Engine"] == "postgres" and db["StorageEncrypted"] and not db["PubliclyAccessible"] and
            db["StorageType"] == "gp2" and db["AllocatedStorage"] == 20 and not db["MonitoringInterval"] and
            db["MasterUsername"] == "stockflow_catalog_admin" and db["DBInstanceStatus"] == "available" and
            db["DBSubnetGroup"]["VpcId"] == "vpc-0a41356475cb51d62" and
            [s["VpcSecurityGroupId"] for s in db["VpcSecurityGroups"]] == [DB_GROUP],
            "Unexpected database")
    host = db["Endpoint"]["Address"]
    require(host.endswith(".us-east-1.rds.amazonaws.com") and db["Endpoint"]["Port"] == 5432,
            "Unexpected PostgreSQL endpoint")
    owner = db["MasterUserSecret"]["SecretArn"]
    require(owner.startswith(f"arn:aws:secretsmanager:{REGION}:{ACCOUNT}:secret:rds!db-"),
            "Unexpected owner secret")
    app = secret(store, "app", database_secret)
    flyway = secret(store, "flyway", database_secret)
    jwt = secret(store, "jwt", lambda: base64.b64encode(secrets.token_bytes(32)).decode())
    tls = secret(store, "tls", tls_material)
    run_once(session, digest, "init", INITIALIZE, {"CATALOG_DB_HOST": host}, {
        "SPRING_DATASOURCE_PASSWORD": owner + ":password::",
        "APP_VERIFIER": app + ":verifier::", "FLYWAY_VERIFIER": flyway + ":verifier::",
        "CATALOG_DB_PASSWORD": app + ":password::",
        "CATALOG_MIGRATION_PASSWORD": flyway + ":password::",
        "CATALOG_TLS_CERTIFICATE": tls + ":certificate::", "CATALOG_TLS_KEY": tls + ":privateKey::",
        "CATALOG_TLS_CA": tls + ":ca::", "CATALOG_RDS_CA": tls + ":rdsCa::", "CATALOG_QA_JWT_KEY": jwt
    })
    print("PostgreSQL initialized, Flyway and catalog grants completed over TLS.")


if __name__ == "__main__":
    try:
        main()
    except ClientError as exc:
        print("AWS operation failed:", exc.operation_name, exc.response["Error"]["Code"],
              exc.response["ResponseMetadata"]["RequestId"], file=sys.stderr)
        sys.exit(1)
    except Exception as exc:
        # Never print native exceptions, credentials, SQL, or the task environment.
        print("Catalog private operation failed:", type(exc).__name__, file=sys.stderr)
        sys.exit(1)
