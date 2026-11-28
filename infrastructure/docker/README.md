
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
