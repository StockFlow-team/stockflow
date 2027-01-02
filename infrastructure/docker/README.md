
# StockFlow - Local Development Infrastructure

## Purpose

Provides the local infrastructure required for
Product Catalog, Inventory Management, and
business automation development.

## Prerequisites

- Docker Desktop
- Docker Compose V2

## Configuration

Copy `.env.example` to `.env` and replace all
credential placeholders with unique local values.

Never commit the `.env` file.

Execute the following commands from
`infrastructure/docker/`.

## Start Infrastructure

    docker compose pull
    docker compose up -d --wait --wait-timeout 180

## Verify Infrastructure

    docker compose ps

## Local Services

| Service | Address |
| --- | --- |
| Catalog PostgreSQL | localhost:5433 |
| Inventory PostgreSQL | localhost:5434 |
| n8n | http://localhost:5678 |
| Mailpit Web UI | http://localhost:8025 |
| Mailpit SMTP | localhost:1025 |

## Observability

`compose.observability.yaml` adds Prometheus and Grafana and exposes the metrics of the eight services to them.
It needs the Compose files of all the services, so start it with the local stack script, from the repository root:

    .\services\identity-management\scripts\Start-LocalStack.ps1 -WithObservability

| Service | Address |
| --- | --- |
| Grafana | http://localhost:3000 |
| Prometheus | http://localhost:9090 |

It is for local development and CI only. See the [observability runbook](../../docs/runbooks/observability.md).

## Database Ownership

Each microservice owns an independent PostgreSQL
instance, database, credentials, and persistent volume.

Database schemas and migrations will be managed
independently by each Spring Boot microservice
using Flyway.

## Container Communication

Containers communicate through Docker service
names and internal container ports.

Database access must remain limited to the
corresponding service.

## Stop Infrastructure

    docker compose down

Persistent volumes are preserved by default.

Do not use the `-v` option unless intentional
data removal is required.

## Deployment

The Compose files of this directory are for local development and for the Quality Gates workflow, which adds
`compose.deploy.yaml` to serve the web and the APIs through Caddy.

AWS does not use them, with one exception: `compose.brokers.yaml` runs Kafka, RabbitMQ and Mailpit on the server of
each environment, with the image versions of `.env.example`. The services run on Amazon ECS. See
[Deploy StockFlow to AWS QA](../../docs/runbooks/qa-deployment.md).
