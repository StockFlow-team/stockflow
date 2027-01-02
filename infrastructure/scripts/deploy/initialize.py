"""Write the first secrets and initialize a new database. Only Terraform runs this script.

secrets   Generate a value for each secret that is still empty.
database  Run one private task that creates the roles of a new database, runs the migrations
          and grants the privileges.

PLATFORM_SPEC describes the work. It has references to secrets, never values. Nothing here prints
a secret, a password verifier, SQL or the message of an unexpected error.
"""
import base64
import datetime as dt
import hashlib
import hmac
import json
import os
import re
import secrets
import sys
import time
import urllib.request

from common import Failure, connect, require

RDS_AUTHORITIES = "https://truststore.pki.rds.amazonaws.com/{region}/{region}-bundle.pem"
CERTIFICATE_DAYS = 730


# Secrets

def database_password():
    # PostgreSQL accepts a SCRAM verifier in CREATE ROLE, so the SQL never has the password.
    password = secrets.token_urlsafe(36)
    salt = secrets.token_bytes(16)
    salted = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, 4096)
    stored = hashlib.sha256(hmac.digest(salted, b"Client Key", "sha256")).digest()
    server = hmac.digest(salted, b"Server Key", "sha256")
    salt64, stored64, server64 = (base64.b64encode(value).decode() for value in (salt, stored, server))
    return {"password": password, "verifier": f"SCRAM-SHA-256$4096:{salt64}${stored64}:{server64}"}


def rds_authorities(region):
    from cryptography import x509
    url = RDS_AUTHORITIES.format(region=region)
    with urllib.request.urlopen(url, timeout=15) as response:
        require(response.url == url, "Unexpected source of the RDS authorities")
        bundle = response.read()
    require(x509.load_pem_x509_certificates(bundle), "The RDS authorities are empty")
    return bundle.decode("ascii")


def certificate(host):
    """Issue a certificate for one host from its own authority. The key of the authority is discarded."""
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID

    now = dt.datetime.now(dt.timezone.utc)
    authority_key, server_key = (ec.generate_private_key(ec.SECP256R1()) for _ in range(2))
    authority = f"StockFlow authority for {host}"[:64]

    def issue(name, key, is_authority):
        builder = (x509.CertificateBuilder()
                   .subject_name(x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, name)]))
                   .issuer_name(x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, authority)]))
                   .public_key(key.public_key())
                   .serial_number(x509.random_serial_number())
                   .not_valid_before(now - dt.timedelta(minutes=5))
                   .not_valid_after(now + dt.timedelta(days=CERTIFICATE_DAYS))
                   .add_extension(x509.SubjectKeyIdentifier.from_public_key(key.public_key()), False)
                   .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(authority_key.public_key()), False)
                   .add_extension(x509.KeyUsage(
                       digital_signature=not is_authority, content_commitment=False, key_encipherment=False,
                       data_encipherment=False, key_agreement=False, key_cert_sign=is_authority,
                       crl_sign=is_authority, encipher_only=False, decipher_only=False), True)
                   .add_extension(x509.BasicConstraints(ca=is_authority, path_length=0 if is_authority else None), True))
        if not is_authority:
            builder = (builder
                       .add_extension(x509.SubjectAlternativeName([x509.DNSName(host)]), False)
                       .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]), False))
        return builder.sign(authority_key, hashes.SHA256()).public_bytes(serialization.Encoding.PEM).decode()

    return {
        "ca": issue(authority, authority_key, True),
        "certificate": issue(host, server_key, False),
        "privateKey": server_key.private_bytes(
            serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()).decode(),
    }


def generate(secret, region):
    kind = secret["kind"]
    if kind == "database":
        return json.dumps(database_password())
    if kind == "password":
        return json.dumps({"password": secrets.token_urlsafe(36)})
    if kind == "key":
        return base64.b64encode(secrets.token_bytes(32)).decode()
    require(kind == "certificate", "Unknown kind of secret")
    return json.dumps({**certificate(secret["host"]), "rdsCa": rds_authorities(region)})


def write_secrets(spec, session):
    store = session.client("secretsmanager")
    created = 0
    for name, secret in sorted(spec["secrets"].items()):
        # A secret with a value keeps it, so a repetition never changes a password in use.
        if store.describe_secret(SecretId=secret["arn"]).get("VersionIdsToStages"):
            continue
        store.put_secret_value(SecretId=secret["arn"], SecretString=generate(secret, spec["region"]))
        created += 1
    print(f"Secrets: {created} generated, {len(spec['secrets']) - created} already had a value.")


# Database

ROLES_SQL = """
DO $provision$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname IN ('stockflow_{key}_app', 'stockflow_{key}_migrator')
             AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR NOT rolcanlogin)) THEN
    RAISE EXCEPTION 'A role has unexpected attributes';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'stockflow_{key}_app') THEN
    CREATE ROLE stockflow_{key}_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '__APP_VERIFIER__';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'stockflow_{key}_migrator') THEN
    CREATE ROLE stockflow_{key}_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '__FLYWAY_VERIFIER__';
  END IF;
  REVOKE ALL ON DATABASE stockflow_{key} FROM PUBLIC;
  GRANT CONNECT ON DATABASE stockflow_{key} TO stockflow_{key}_app, stockflow_{key}_migrator;
  REVOKE CREATE ON SCHEMA public FROM PUBLIC;
  GRANT USAGE, CREATE ON SCHEMA public TO stockflow_{key}_migrator;
  GRANT USAGE ON SCHEMA public TO stockflow_{key}_app;
END;
$provision$;
"""


def roles_sql(key):
    """The owner of the database runs it. An existing role keeps its password and its attributes."""
    return ROLES_SQL.replace("{key}", key)


def grants_sql(key, tables):
    """The migration role runs it after the migrations.

    The default privileges come last. They apply only to tables that a later migration creates,
    so the tables of today keep exactly the privileges of the list.
    """
    for name, privileges in tables.items():
        require(re.fullmatch(r"[a-z_]+", name) and re.fullmatch(r"(SELECT|INSERT|UPDATE|DELETE)(, (SELECT|INSERT|UPDATE|DELETE))*", privileges),
                f"Unexpected privileges on {name}")
    return "\n".join([
        *(f"GRANT {privileges} ON public.{name} TO stockflow_{key}_app;" for name, privileges in sorted(tables.items())),
        f"ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stockflow_{key}_app;",
        f"ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO stockflow_{key}_app;",
    ]) + "\n"


# The image of the service has no PostgreSQL client, so the service itself runs the SQL. It starts
# twice, reachable only from the task: as the owner for the roles, and as usual for the migrations.
TASK = r"""
set -eu
umask 077
cd /app/runtime
export SERVER_ADDRESS=127.0.0.1 STOCKFLOW_GRPC_HOST=127.0.0.1
pid=
trap 'rm -f roles.sql; if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || :; fi' EXIT
as_owner() {
    export "SPRING_DATASOURCE_USERNAME=stockflow_${SERVICE_KEY}_admin" "SPRING_DATASOURCE_PASSWORD=$OWNER_PASSWORD"
    export SPRING_FLYWAY_ENABLED=false SPRING_SQL_INIT_MODE=always SPRING_SQL_INIT_SEPARATOR='^^^ END OF SCRIPT ^^^'
    export SPRING_SQL_INIT_SCHEMALOCATIONS=file:/app/runtime/roles.sql
    exec /usr/local/bin/start-"$SERVICE_KEY"
}
as_service() {
    export SPRING_FLYWAY_LOCATIONS=classpath:db/migration,filesystem:/app/runtime/callbacks
    exec /usr/local/bin/start-"$SERVICE_KEY"
}
run_until_ready() {
    "$1" >/dev/null 2>&1 &
    pid=$!
    for i in $(seq 1 90); do
        kill -0 "$pid" 2>/dev/null || return 1
        if curl -fsS --max-time 4 --cacert "$SERVICE_KEY.pem" --resolve "$SERVICE_HOST:$SERVER_PORT:127.0.0.1" \
            "https://$SERVICE_HOST:$SERVER_PORT/actuator/health/readiness" 2>/dev/null | grep -q '"status":"UP"'; then
            kill -TERM "$pid"
            wait "$pid" || [ "$?" -eq 143 ]
            pid=
            return 0
        fi
        sleep 2
    done
    return 1
}

for verifier in "$APP_VERIFIER" "$FLYWAY_VERIFIER"; do
    printf '%s' "$verifier" | grep -Eq '^SCRAM-SHA-256\$4096:[A-Za-z0-9+/=]+\$[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$' || exit 10
done
printf '%s' "$ROLES_SQL" | sed -e "s|__APP_VERIFIER__|$APP_VERIFIER|" -e "s|__FLYWAY_VERIFIER__|$FLYWAY_VERIFIER|" > roles.sql
unset verifier APP_VERIFIER FLYWAY_VERIFIER

run_until_ready as_owner || exit 11
unset OWNER_PASSWORD
rm -f roles.sql

mkdir -p callbacks
printf '%s' "$GRANTS_SQL" > callbacks/afterMigrate__grants.sql
run_until_ready as_service || exit 12
"""
EXIT_CODES = {
    10: "a password verifier is invalid",
    11: "the database roles could not be created",
    12: "a migration, a privilege or the readiness check failed",
}


def task_environment(spec):
    """The variables of the service with its events off, plus those of the script."""
    return {
        **{name: "false" if name.endswith("_EVENTS_ENABLED") else value for name, value in spec["variables"].items()},
        "SERVICE_KEY": spec["service"],
        "SERVICE_HOST": spec["host"],
        "ROLES_SQL": roles_sql(spec["service"]),
        "GRANTS_SQL": grants_sql(spec["service"], spec["tables"]),
    }


def task_secrets(spec):
    """Only this task receives the password of the owner and the password verifiers."""
    return {
        **spec["secrets"],
        "OWNER_PASSWORD": spec["owner_secret"] + ":password::",
        "APP_VERIFIER": spec["app_secret"] + ":verifier::",
        "FLYWAY_VERIFIER": spec["flyway_secret"] + ":verifier::",
    }


def never_started(task):
    """Whether the task failed before its first container ran. Repeating it then is safe.

    A new endpoint policy can take a minute to apply, so the secrets or the image can be denied at first.
    """
    return task.get("stopCode") == "TaskFailedToStart" and not task.get("startedAt")


def initialize_database(spec, session, pause=time.sleep):
    ecs = session.client("ecs")
    service, name = spec["service"], f"stockflow-{spec['environment']}-{spec['name']}-init"
    definition = ecs.register_task_definition(
        family=name, executionRoleArn=spec["execution_role"], networkMode="awsvpc",
        requiresCompatibilities=["FARGATE"], cpu="512", memory="1024",
        runtimePlatform={"operatingSystemFamily": "LINUX", "cpuArchitecture": "X86_64"},
        volumes=[{"name": "runtime"}],
        containerDefinitions=[{
            "name": "initialize", "image": spec["image"], "user": "10001:10001",
            "essential": True, "readonlyRootFilesystem": True,
            "linuxParameters": {"capabilities": {"drop": ["ALL"]}},
            "entryPoint": ["/bin/sh", "-c"], "command": [TASK],
            "mountPoints": [{"sourceVolume": "runtime", "containerPath": "/app/runtime"}],
            "environment": [{"name": key, "value": value} for key, value in task_environment(spec).items()],
            "secrets": [{"name": key, "valueFrom": value} for key, value in task_secrets(spec).items()],
        }],
        tags=[{"key": "Environment", "value": spec["environment"]}, {"key": "Service", "value": spec["name"]}],
    )["taskDefinition"]["taskDefinitionArn"]
    running = None
    try:
        for wait in (0, 30, 60, 120):
            if wait:
                print(f"{service}: the task could not read its image or its secrets yet. Next attempt in {wait} seconds.")
                pause(wait)
            result = ecs.run_task(
                cluster=spec["cluster"], taskDefinition=definition, launchType="FARGATE", platformVersion="1.4.0",
                count=1, enableExecuteCommand=False,
                networkConfiguration={"awsvpcConfiguration": {
                    "subnets": [spec["subnet"]], "securityGroups": [spec["security_group"]], "assignPublicIp": "DISABLED",
                }})
            require(result["tasks"] and not result["failures"],
                    f"{service}: the task was rejected: {[failure.get('reason') for failure in result['failures']]}")
            running = result["tasks"][0]["taskArn"]
            print(f"{service}: initializing the database with {running.rsplit('/', 1)[-1]}")
            ecs.get_waiter("tasks_stopped").wait(
                cluster=spec["cluster"], tasks=[running], WaiterConfig={"Delay": 5, "MaxAttempts": 120})
            task = ecs.describe_tasks(cluster=spec["cluster"], tasks=[running])["tasks"][0]
            running = None
            if not never_started(task):
                break
        else:
            # The reason names the missing permission or secret, never its value.
            raise Failure(f"{service}: the task never started: {task.get('stoppedReason')}")
        code = task["containers"][0].get("exitCode")
        require(code == 0, f"{service}: {EXIT_CODES.get(code, f'the task stopped with exit code {code}')}")
        print(f"{service}: database ready")
    finally:
        if running:
            ecs.stop_task(cluster=spec["cluster"], task=running, reason="Initialization interrupted")
        ecs.deregister_task_definition(taskDefinition=definition)
        ecs.delete_task_definitions(taskDefinitions=[definition])


def run():
    require(len(sys.argv) == 2 and sys.argv[1] in ("secrets", "database"), "Only Terraform runs this script.")
    spec = json.loads(os.environ["PLATFORM_SPEC"])
    session = connect({"environment": spec.get("environment", "this environment"),
                       "account_id": spec["account_id"], "region": spec["region"]})
    write_secrets(spec, session) if sys.argv[1] == "secrets" else initialize_database(spec, session)


if __name__ == "__main__":
    sys.stdout.reconfigure(line_buffering=True)
    try:
        run()
    except Failure as failure:
        print(f"FAILED: {failure}", file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        # An unexpected message could quote a value, so only an AWS error code is printed.
        code = getattr(error, "response", {}).get("Error", {}).get("Code", "")
        operation = getattr(error, "operation_name", "")
        print(f"FAILED: {type(error).__name__} {operation} {code}".rstrip(), file=sys.stderr)
        sys.exit(1)
