# AWS infrastructure

QA and Production use the same Terraform definition in two accounts. Each environment has its own settings,
backend and state. Production has only its network, its Elastic IP and one server today.

| Path in `infrastructure/terraform` | Content |
| --- | --- |
| `modules/platform` | The complete platform. `services.tf` has the map of the eight services. |
| `modules/networking`, `security`, `compute` | The parts that Production had before the platform |
| `environments/<name>/settings.json` | Everything that differs: account, addresses, sizes, protection and limits |
| `environments/<name>/main.tf` | The same file in both. It reads the settings and calls the module. |
| `environments/production/moved.tf` | The new addresses of the resources that Production already had |

The account ID is only in `settings.json` and in the backend example. The scripts of
`infrastructure/scripts/deploy` read the same file.

## Overview

```mermaid
flowchart LR
    client["Browser, desktop, mobile"] -->|HTTPS| gateway["API Gateway"]
    gateway -->|"VPC link, HTTP"| alb["Private load balancer"]

    subgraph vpc["VPC"]
        alb -->|HTTPS| services["Eight services on Fargate"]
        alb -->|HTTPS| web["S3 endpoint"]
        services -->|TLS| databases[("Eight PostgreSQL databases")]
        services -->|"gRPC with TLS"| nlb["Private TCP balancer"]
        nlb --> catalog["Product Catalog"]
        services --> server["Server: Kafka, RabbitMQ, Mailpit"]
        services --> endpoints["ECR, logs and secrets endpoints"]
    end

    web --> bucket[("Web files in S3")]
```

- **Entry.** API Gateway knows every public route and answers 404 to any other path. The load balancer accepts the
  same paths and translates them to those of each service. `/actuator` is never public. The limits of requests are
  in the settings, and login and registration have stricter ones.
- **Services.** Each one is a Fargate task without a public address, with a read-only disk and no AWS permissions of
  its own. All of them run in the first zone.
- **Databases.** One private, encrypted instance for each service. The service uses an application role that can only
  use its tables. A second role runs the migrations.
- **Private subnets.** They have no way to the Internet. They reach AWS through endpoints whose policies name the
  repositories, the log groups and the secrets that the tasks need.
- **Brokers.** Kafka, RabbitMQ and Mailpit run with Docker Compose on one server. It has an Elastic IP to download
  images, and no port open to the Internet in QA. A broker port accepts only the security groups of the services that use it.
- **Names.** `catalog`, `kafka`, `rabbitmq` and `mail` are private names of `<environment>.stockflow.internal`.

## Two phases

`images` maps each service to the digest of its image, and is empty by default.

1. Without digests, an apply creates the base: network, databases, secrets, repositories, brokers and public entry.
2. With digests, it initializes each database and creates each service.

Both phases are the same command. A digest that did not change changes nothing. A new one replaces one task
definition and updates one service.

## Secrets

Terraform creates the secrets without a value. [initialize.py](../../infrastructure/scripts/deploy/initialize.py) writes
each value directly to Secrets Manager, only if the secret is empty. No value reaches the state, a plan or a log.

| Secret | Content | Who reads it |
| --- | --- | --- |
| `stockflow/<environment>/<service>/app`, `/flyway` | Passwords of the two roles | The service |
| `stockflow/<environment>/<service>/tls` | Its certificate, its authority and the RDS authorities | The service. The users of Catalog read only its authority. |
| `stockflow/<environment>/shared/jwt` | Key that signs the sessions | All services |
| `stockflow/<environment>/brokers/rabbitmq` | Password of RabbitMQ | The server, Alerts and Notifications |
| `stockflow/<environment>/brokers/mail` | Certificate of Mailpit | The server. Notifications reads only its authority. |
| `rds!db-...` | Owner password, which RDS manages | Only the initialization task of that database |

## Database initialization

A new database needs one private task, which uses the image of the service because nothing else can reach the
database. It starts the service twice, reachable only from inside the task: first as the owner, to create the two roles,
and then as usual, to run the migrations and grant the privileges of the map. The privileges by default, for tables
that a later migration creates, come last. The task repeats safely: existing roles keep their password.

It runs once for each database. A new image does not repeat it, and its migrations run when the service starts.

## Limits of AWS Academy

| Limit | Consequence |
| --- | --- |
| No new roles | Everything uses `LabRole` and `LabInstanceProfile`. The endpoint policies accept only that role. |
| No Cloud Map | A private DNS zone and a TCP load balancer replace it for gRPC. |
| The Object Lock configuration of a bucket cannot be read | `bootstrap.py` creates the two buckets. Terraform manages who can read the web one. |
| The server stops with the session | The brokers start with the server. Its private address and its disk remain. |
| Limited budget | One zone, small sizes, and [a script to pause](../runbooks/qa-deployment.md#pause-and-resume). |

## Protection

`prevent_destroy` covers the databases, the secrets, the repositories, the cluster, the Elastic IP and the server.
The databases also have deletion protection in AWS. Before every apply,
[plan_guard.py](../../infrastructure/scripts/deploy/plan_guard.py) fails if a plan would delete, replace or forget one of them.

See [the deployment runbook](../runbooks/qa-deployment.md), [Terraform operations](../runbooks/terraform-operations.md),
[the change policy](../governance/infrastructure-change-policy.md) and
[ADR-008](../adr/ADR-008-one-platform-definition.md).
