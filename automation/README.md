
# StockFlow Business Automation

## Overview

This directory contains the business automation workflows
implemented using n8n for the StockFlow platform.

The initial workflow monitors inventory quantities and
generates consolidated low-stock email notifications
through the local Mailpit SMTP service.

## Architecture

The workflow integrates with the authenticated REST API
provided by the Inventory Management microservice.

n8n operates as an independent automation component and
does not access microservice databases directly.

Authentication, authorization, and tenant isolation are
enforced by the Inventory Management microservice.

The existing integration between Product Catalog and
Inventory Management remains unchanged.

## Directory Structure

```text
automation/
├── n8n/
│   └── workflows/
│       └── low-stock-notification.json
└── README.md
```

## Prerequisites

- Docker Desktop
- Docker Compose
- Product Catalog microservice
- Inventory Management microservice
- n8n
- Mailpit
- Valid local development environment configuration

## Starting the Local Environment

From the repository root:

```powershell
Set-Location infrastructure/docker

docker compose -f compose.yaml -f compose.catalog.yaml -f compose.inventory.yaml up -d --wait --wait-timeout 180
```

## Local Service Access

| Service | URL |
|---|---|
| n8n | http://localhost:5678 |
| Mailpit | http://localhost:8025 |
| Product Catalog | http://localhost:8081 |
| Inventory Management | http://localhost:8082 |

## Workflow Configuration

### Import Workflow

Import the following file into the n8n editor:

```text
automation/n8n/workflows/low-stock-notification.json
```

Credentials must be configured separately after importing
the workflow.

### API Authentication

From the repository root, generate a local development
JWT using an authorized test tenant:

```powershell
$tenantId = [guid](Read-Host "Enter test tenant UUID")

$token = & .\services\product-catalog\scripts\New-LocalToken.ps1 `
    -TenantId $tenantId `
    -Scope "inventory.read"

Set-Clipboard -Value "Bearer $token"
```

Create a Header Auth credential in n8n.

| Property | Value |
|---|---|
| Credential Name | StockFlow Inventory Local JWT |
| Name | Authorization |
| Value | Bearer followed by the generated JWT |

Associate this credential with the Get Inventory Items
node.

Local development tokens must be renewed after expiration.

### SMTP Configuration

Create an SMTP credential in n8n using the local Mailpit
service.

| Property | Value |
|---|---|
| Credential Name | StockFlow Mailpit SMTP |
| Host | mailpit |
| Port | 1025 |
| User | Empty |
| Password | Empty |
| SSL/TLS | Disabled |
| Disable STARTTLS | Enabled |

Associate this credential with the Send Low-Stock
Notification node.

### Monitoring Configuration

The Configure Monitoring node defines the monitoring
threshold, notification sender, and notification recipient.

The default threshold is 10 units.

An inventory item is considered low stock when its
available quantity is less than or equal to the
configured threshold.

## Workflow Execution

The workflow consists of six nodes:

1. Manual Trigger
2. Configure Monitoring
3. Get Inventory Items
4. Evaluate Low Stock
5. Has Low Stock?
6. Send Low-Stock Notification

Execute the workflow manually from the n8n editor.

When low-stock items are detected, the workflow generates
one consolidated email notification.

When no low-stock items are detected, the workflow
terminates successfully without sending an email.

## Inventory API Integration

The workflow uses the internal Docker service address:

```http
GET http://inventory-management:8082/api/v1/inventory/items?maxQuantity=10
```

The threshold is obtained dynamically from the
Configure Monitoring node.

The HTTP request uses a 10-second timeout and stops
workflow execution when the API returns an error.

The workflow validates the response structure and
detects recognized incomplete pagination results.

## Functional Validation

| Test Case | Expected Result |
|---|---|
| Sufficient stock | No notification |
| Low stock | Email notification |
| Stock equal to threshold | Email notification |
| Stock above threshold | No notification |
| Different tenant | No cross-tenant data |
| Invalid JWT | HTTP 401 and workflow termination |
| Workflow import | Successful execution after credential configuration |

## Security Considerations

- The workflow uses a read-only inventory JWT.
- Sensitive credentials are excluded from version control.
- Tenant ownership is determined by the authenticated
  security context.
- n8n does not access microservice databases directly.
- Mailpit is intended exclusively for local testing.
- Local development authentication must not be exposed
  publicly.
- Environment files and encryption keys must not be
  committed to the repository.

## Current Limitations

This implementation is intended for controlled local
development and integration testing.

The following capabilities remain outside the current scope:

- Automatic JWT renewal
- Scheduled workflow execution
- Persistent notification deduplication
- Full pagination of large inventory datasets
- Production email delivery
- Cloud deployment
- Event-driven notification processing

These capabilities may be introduced during subsequent
development iterations.
