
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

## Current Status

This configuration is intended exclusively for
local development.

Cloud deployment and production security
configuration will be implemented separately.

## Cloud Deployment Configuration

The StockFlow application stack supports an initial Docker Compose deployment using the existing Product Catalog, Inventory Management, PostgreSQL, n8n, and Mailpit services.

The additional `compose.deploy.yaml` file provides a Caddy web gateway for static frontend delivery and REST API routing.

The frontend uses relative API paths, allowing the same application build to operate across independent deployment environments.

Deployment credentials must be generated independently for QA and Production. The `.env.deploy.example` file provides configuration placeholders and must not contain actual secrets.

The initial gateway configuration restricts access to the local network interface. Remote administrative validation is performed through AWS Systems Manager.

Due to AWS Academy CloudFront permission restrictions, the initial deployment uses private S3 release storage and EC2-based frontend delivery. Direct S3 hosting remains a pending architecture requirement.

Public authenticated access requires valid HTTPS configuration and backend security validation.

The existing Terraform remote state buckets must not be used for application artifacts.
