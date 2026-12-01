
#!/usr/bin/env bash

set -euo pipefail

COMPOSE_VERSION="v5.6.1"
COMPOSE_ASSET="docker-compose-linux-x86_64"
COMPOSE_DIRECTORY="/usr/local/lib/docker/cli-plugins"

echo "=== STOCKFLOW CONTAINER RUNTIME ==="

if [ "$(uname -m)" != "x86_64" ]; then
    echo "Unsupported CPU architecture."
    exit 1
fi

echo "[01] Installing Docker Engine"

sudo dnf install -y docker

echo "[02] Enabling Docker service"

sudo systemctl enable --now docker

echo "[03] Preparing Docker Compose installation"

TEMP_DIRECTORY="$(mktemp -d)"

trap 'rm -rf "$TEMP_DIRECTORY"' EXIT

BASE_URL="https://github.com/docker/compose/releases/download/${COMPOSE_VERSION}"

curl -fSL \
    "${BASE_URL}/${COMPOSE_ASSET}" \
    -o "${TEMP_DIRECTORY}/${COMPOSE_ASSET}"

curl -fSL \
    "${BASE_URL}/checksums.txt" \
    -o "${TEMP_DIRECTORY}/checksums.txt"

echo "[04] Verifying Docker Compose checksum"

(
    cd "$TEMP_DIRECTORY"

    awk -v file="$COMPOSE_ASSET" \
        '$2 == file || $2 == "*" file' \
        checksums.txt > compose.sha256

    test -s compose.sha256

    sha256sum -c compose.sha256
)

echo "[05] Installing Docker Compose plugin"

sudo install -d -m 0755 "$COMPOSE_DIRECTORY"

sudo install -m 0755 \
    "${TEMP_DIRECTORY}/${COMPOSE_ASSET}" \
    "${COMPOSE_DIRECTORY}/docker-compose"

echo "[06] Creating application directory"

sudo install -d -m 0750 /opt/stockflow

echo "[07] Validating runtime"

sudo docker version

sudo docker compose version

sudo systemctl is-active docker

sudo systemctl is-enabled docker

echo "=== STOCKFLOW CONTAINER RUNTIME READY ==="
