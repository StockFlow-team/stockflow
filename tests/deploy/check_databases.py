"""Run the SQL that initializes each database against a local PostgreSQL 17, twice.

  python tests/deploy/check_databases.py

It needs Docker. It creates one container without volumes or ports and removes it at the end.
The roles and the privileges come from the initializer and from the service map of Terraform, and
the tables from the migrations of each service.
"""
import re
import subprocess
import sys
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

import support
from common import require
from initialize import database_password, grants_sql, roles_sql

IMAGE = "postgres:17-bookworm"
CONTAINER = f"stockflow-database-check-{uuid.uuid4().hex[:8]}"


def service_map():
    """Read the short name, the name and the tables of each service. terraform fmt keeps this layout stable."""
    text = (support.ROOT / "infrastructure/terraform/modules/platform/services.tf").read_text(encoding="utf-8")
    entries = re.split(r"^    (\w+) = \{$", text[text.index("  default = {"):], flags=re.M)[1:]
    return {key: (re.search(r'^ +name += "([^"]+)"', body, re.M)[1],
                  dict(re.findall(r'(\w+) += "([A-Z, ]+)"', re.search(r"tables += \{(.*?)\}", body, re.S)[1])))
            for key, body in zip(entries[::2], entries[1::2])}


def psql(database, user, sql, password=None):
    """Return the exit code and the output. The owner and the services use their password, as in RDS."""
    process = subprocess.run(
        ["docker", "exec", "-i", "-e", f"PGPASSWORD={password or 'superuser'}", CONTAINER,
         "psql", "-h", "127.0.0.1", "-U", user, "-d", database, "-v", "ON_ERROR_STOP=1", "-qtAX", "-f", "-"],
        input=sql.encode(), capture_output=True)
    return process.returncode, process.stdout.decode().strip(), process.stderr.decode().strip()


def check(key, name, tables):
    database, owner, app, migrator = (f"stockflow_{key}{suffix}" for suffix in ("", "_admin", "_app", "_migrator"))
    app_secret, migrator_secret = database_password(), database_password()

    def run(user, sql, password):
        code, output, error = psql(database, user, sql, password)
        require(code == 0, f"{key}: {user}: {error}")
        return output

    def denied(sql):
        code, _, error = psql(database, app, sql, app_secret["password"])
        require(code != 0 and "permission denied" in error, f"{key}: the application role could run: {sql}")

    def roles(first, second):
        return roles_sql(key).replace("__APP_VERIFIER__", first["verifier"]).replace("__FLYWAY_VERIFIER__", second["verifier"])

    # The owner of an RDS database can create roles but is not a superuser.
    for sql in (f"CREATE ROLE {owner} LOGIN CREATEROLE CREATEDB PASSWORD 'owner'", f"CREATE DATABASE {database} OWNER {owner}"):
        code, _, error = psql("postgres", "postgres", sql)
        require(code == 0, error)

    migrations = sorted((support.ROOT / "services" / name / "src/main/resources/db/migration").glob("V*.sql"),
                        key=lambda path: int(re.match(r"V(\d+)", path.name)[1]))
    run(owner, roles(app_secret, migrator_secret), "owner")
    run(migrator, "CREATE TABLE flyway_schema_history (version text);" + "".join(
        path.read_text(encoding="utf-8") for path in migrations), migrator_secret["password"])
    run(migrator, grants_sql(key, tables), migrator_secret["password"])

    # The second time has other passwords. The existing ones must stay, or the services would stop working.
    run(owner, roles(database_password(), database_password()), "owner")
    run(migrator, grants_sql(key, tables), migrator_secret["password"])

    found = run(app, "SELECT table_name, string_agg(privilege_type, ', ' ORDER BY privilege_type) FROM information_schema.role_table_grants "
                     f"WHERE grantee = '{app}' GROUP BY table_name", app_secret["password"])
    expected = {table: ", ".join(sorted(privileges.split(", "))) for table, privileges in tables.items()}
    require(dict(line.split("|") for line in found.splitlines()) == expected, f"{key}: unexpected privileges: {found}")
    created = run(migrator, f"SELECT tablename FROM pg_tables WHERE tableowner = '{migrator}'", migrator_secret["password"])
    require(set(created.split()) == {*tables, "flyway_schema_history"}, f"{key}: the map does not have the tables {created.split()}")

    for table, privileges in tables.items():
        column = run(app, f"SELECT column_name FROM information_schema.columns WHERE table_name = '{table}' "
                          "AND is_identity = 'NO' LIMIT 1", app_secret["password"])
        # EXPLAIN checks the privileges without changing anything.
        for privilege, sql in (("SELECT", f"EXPLAIN SELECT * FROM {table}"), ("INSERT", f"EXPLAIN INSERT INTO {table} DEFAULT VALUES"),
                               ("UPDATE", f"EXPLAIN UPDATE {table} SET {column} = {column}"), ("DELETE", f"EXPLAIN DELETE FROM {table}")):
            run(app, sql, app_secret["password"]) if privilege in privileges else denied(sql)
    denied("CREATE TABLE stolen (id int)")
    denied("SELECT * FROM flyway_schema_history")
    denied(f"TRUNCATE {next(iter(tables))}")

    # A later migration needs no grant of its own, also with a sequence.
    run(migrator, "CREATE TABLE later (id bigserial PRIMARY KEY, note text)", migrator_secret["password"])
    result = run(app, "INSERT INTO later (note) VALUES ('a'); UPDATE later SET note = 'b'; SELECT note FROM later; DELETE FROM later;",
                 app_secret["password"])
    require(result == "b", f"{key}: the application role cannot use a later table")
    attributes = run(owner, "SELECT bool_or(rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls) "
                            f"FROM pg_roles WHERE rolname IN ('{app}', '{migrator}')", "owner")
    require(attributes == "f", f"{key}: a role has too many attributes")
    return f"PASS {key}: {len(tables)} tables, twice, and a later one"


def main():
    services = service_map()
    require(len(services) == 8, "Expected eight services")
    subprocess.run(["docker", "run", "-d", "--rm", "--name", CONTAINER, "-e", "POSTGRES_PASSWORD=superuser",
                    "-e", "POSTGRES_INITDB_ARGS=--auth-host=scram-sha-256", "--tmpfs", "/var/lib/postgresql/data", IMAGE],
                   check=True, stdout=subprocess.DEVNULL)
    try:
        # The image starts a temporary server first, without TCP, so this waits for the final one.
        deadline = time.monotonic() + 60
        while psql("postgres", "postgres", "SELECT 1")[0]:
            require(time.monotonic() < deadline, "PostgreSQL did not start")
            time.sleep(1)
        with ThreadPoolExecutor(4) as pool:
            for result in pool.map(lambda item: check(item[0], *item[1]), services.items()):
                print(result)
    finally:
        subprocess.run(["docker", "stop", "-t", "1", CONTAINER], stdout=subprocess.DEVNULL)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        sys.exit(f"FAILED: {error}")
