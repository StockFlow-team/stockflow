
import base64
import hashlib
import hmac
import json
import os
import secrets
import time
import uuid

from pathlib import Path


secret = secrets.token_hex(32)
tenant = str(uuid.uuid4())
other_tenant = str(uuid.uuid4())

config = {
    "TZ": "America/Guayaquil",
    "POSTGRES_IMAGE": "postgres:17-bookworm",
    "N8N_IMAGE": "docker.n8n.io/n8nio/n8n:2.49.8",
    "MAILPIT_IMAGE": "ghcr.io/axllent/mailpit:v1.33.1",
    "KAFKA_IMAGE": "apache/kafka:3.9.2",
    "RABBITMQ_IMAGE": "rabbitmq:4.2.9-management-alpine",
    "PROMETHEUS_IMAGE": "prom/prometheus:v3.13.7",
    "GRAFANA_IMAGE": "grafana/grafana:13.4.1",
    "CATALOG_DB_NAME": "stockflow_catalog",
    "CATALOG_DB_USER": "catalog_ci",
    "CATALOG_DB_PASSWORD": secrets.token_hex(24),
    "CATALOG_DB_PORT": "5433",
    "PRODUCT_CATALOG_HTTP_PORT": "8081",
    "PRODUCT_CATALOG_GRPC_PORT": "9091",
    "INVENTORY_DB_NAME": "stockflow_inventory",
    "INVENTORY_DB_USER": "inventory_ci",
    "INVENTORY_DB_PASSWORD": secrets.token_hex(24),
    "INVENTORY_DB_PORT": "5434",
    "INVENTORY_HTTP_PORT": "8082",
    "IDENTITY_DB_USER": "identity_ci",
    "IDENTITY_DB_PASSWORD": secrets.token_hex(24),
    "EXPIRATION_DB_USER": "expiration_ci",
    "EXPIRATION_DB_PASSWORD": secrets.token_hex(24),
    "MONITORING_DB_USER": "monitoring_ci",
    "MONITORING_DB_PASSWORD": secrets.token_hex(24),
    "ALERT_DB_USER": "alert_ci",
    "ALERT_DB_PASSWORD": secrets.token_hex(24),
    "NOTIFICATION_DB_USER": "notification_ci",
    "NOTIFICATION_DB_PASSWORD": secrets.token_hex(24),
    "REPLENISHMENT_DB_USER": "replenishment_ci",
    "REPLENISHMENT_DB_PASSWORD": secrets.token_hex(24),
    "RABBITMQ_USER": "stockflow_ci",
    "RABBITMQ_PASSWORD": secrets.token_hex(24),
    "PROMETHEUS_PORT": "9090",
    "GRAFANA_PORT": "3000",
    "GRAFANA_ADMIN_PASSWORD": secrets.token_hex(24),
    "STOCKFLOW_LOCAL_JWT_SECRET": secret,
    "N8N_PORT": "5678",
    "N8N_ENCRYPTION_KEY": secrets.token_hex(32),
    "MAILPIT_SMTP_PORT": "1025",
    "MAILPIT_HTTP_PORT": "8025",
    "STOCKFLOW_SITE": ":8080",
    "STOCKFLOW_HTTP_BIND": "127.0.0.1:8080:8080",
    "STOCKFLOW_HTTPS_BIND": "127.0.0.1:8443:443",
}


def encode(value):
    return base64.urlsafe_b64encode(value).decode().rstrip("=")


def issue_token(tenant_id, scope):
    now = int(time.time())

    header = {"alg": "HS256", "typ": "JWT"}

    payload = {
        "iss": "stockflow-local",
        "aud": ["stockflow-local"],
        "sub": "stockflow-ci",
        "tenant_id": tenant_id,
        "scope": scope,
        "iat": now,
        "exp": now + 7200,
    }

    unsigned = ".".join(
        encode(json.dumps(value, separators=(",", ":")).encode())
        for value in (header, payload)
    )

    signature = hmac.new(
        secret.encode(),
        unsigned.encode(),
        hashlib.sha256,
    ).digest()

    return unsigned + "." + encode(signature)


full_scope = (
    "catalog.read catalog.write "
    "inventory.read inventory.write"
)

tokens = {
    "CI_ACCESS_TOKEN": issue_token(tenant, full_scope),
    "CI_READ_TOKEN": issue_token(
        tenant, "catalog.read inventory.read"
    ),
    "CI_OTHER_TOKEN": issue_token(other_tenant, full_scope),
}

for name, value in config.items():
    if any(word in name for word in ("PASSWORD", "SECRET", "KEY")):
        print(f"::add-mask::{value}")

for token in tokens.values():
    print(f"::add-mask::{token}")

path = Path(os.environ["RUNNER_TEMP"]) / "stockflow.env"

path.write_text(
    "".join(f"{key}={value}\n" for key, value in config.items())
)

path.chmod(0o600)

with open(os.environ["GITHUB_ENV"], "a") as env:
    env.write(f"CI_ENV_FILE={path}\n")
    env.write("STOCKFLOW_BASE_URL=http://127.0.0.1:8080\n")

    for name, token in tokens.items():
        env.write(f"{name}={token}\n")

print("Isolated CI environment configured.")
