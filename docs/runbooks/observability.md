# Platform Observability

Prometheus reads technical metrics from the eight services every 15 seconds, and Grafana shows them in one dashboard.

- **Local only.** QA does not expose metrics: its services have no `/actuator/prometheus`, and the public address never serves `/actuator`.
- This is not `monitoring-management` (MS-05), a business service that compares the stock of products with their thresholds.

## Start

Requires JDK 21, Docker Desktop and PowerShell. Build the eight images the first time and after changing a service:
images from before STF-50 have no metrics, and Prometheus reports their services as down. From the repository root:

```powershell
foreach ($s in 'product-catalog', 'inventory-management', 'identity-management', 'expiration-management',
        'monitoring-management', 'alert-management', 'notification-management', 'replenishment-management') {
    & ".\services\$s\gradlew.bat" -p ".\services\$s" bootJar
    docker build -f "services/$s/Dockerfile" -t "stockflow/${s}:0.1.0-local" .
}
```

Then start the stack:

```powershell
.\services\identity-management\scripts\Start-LocalStack.ps1 -WithObservability
```

The script starts the eight services, Prometheus and Grafana, and keeps the existing data and credentials.

| Page | Address |
| --- | --- |
| Dashboard | http://localhost:3000/d/stockflow-platform |
| Prometheus targets | http://localhost:9090/targets |
| Prometheus alerts | http://localhost:9090/alerts |

Both listen on this computer only. The dashboard needs no login. To sign in to Grafana as `admin`, use the value of
`GRAFANA_ADMIN_PASSWORD` in `infrastructure/docker/.env.identity-local`, which Git ignores. Grafana reads it only on
its first start.

If a port is in use, set `PROMETHEUS_PORT` or `GRAFANA_PORT` in that same file and run the script again.

## Dashboard

It refreshes every 10 seconds. Traffic, errors and latency leave out the `/actuator` requests, such as health checks.

| Panel | Meaning |
| --- | --- |
| Services up | How many of the 8 services Prometheus can read |
| Service state | Up or Down for each service |
| Active alerts | Pending alerts, whose condition has just started, and firing ones. Normally empty |
| Requests per second | Traffic of each service. Zero without traffic |
| 5xx errors | Percentage of requests that failed because of the service. The dashed line is the 5% limit of the alert |
| p95 latency | 95% of the requests were faster than this. Empty without traffic |
| Pending messages | Work that is stored and not delivered yet. See below |
| JVM memory | Memory in use by each Java process |
| Database connections in use | Connections that are running something at that moment |

Pending messages has two types:

- `outbox`: events of Inventory and Monitoring that Kafka has not received, and requests of Alerts that RabbitMQ has not received.
- `delivery`: emails that Notifications has not sent yet, including the ones that it will retry.

It is normally zero. A line that keeps rising means that a broker or the email server does not answer.
A gap means that the service could not read its database.

## Alerts

| Alert | Condition | Severity |
| --- | --- | --- |
| `StockFlowServiceDown` | Prometheus cannot read a service for 30 seconds | critical |
| `StockFlowHighErrorRate` | More than 5% of the requests of a service fail with 5xx for 2 minutes | warning |

Alerts are only visible in Grafana and Prometheus. Nothing sends them by email or chat.

### Demonstrate an alert

1. Stop a service:

   ```powershell
   docker stop stockflow-stf38-expiration-management-1
   ```

2. Within about a minute, the dashboard shows 7 / 8 and `StockFlowServiceDown` changes from Pending to Firing.
3. Start it again:

   ```powershell
   docker start stockflow-stf38-expiration-management-1
   ```

4. The alert disappears when the service answers again, normally in less than a minute.

### Demonstrate pending messages

Stop Kafka with `docker stop stockflow-stf38-kafka-1` and register a stock movement. The `outbox` line of Inventory
rises. Start it with `docker start stockflow-stf38-kafka-1` and the line returns to zero.

## Verify

```powershell
python .\tests\quality\observability.py --isolated
```

It checks the targets, the alert rules and every dashboard query. CI runs it too, and there it also checks that the
web gateway never returns metrics. To check a local gateway, add `--gateway` and its port.

After editing the Prometheus files, validate them from the repository root:

```powershell
$files = "${PWD}/infrastructure/observability/prometheus:/etc/prometheus:ro"
docker run --rm -v $files --entrypoint promtool prom/prometheus:v3.13.7 check config /etc/prometheus/prometheus.yml
docker run --rm -v $files --entrypoint promtool prom/prometheus:v3.13.7 check rules /etc/prometheus/alerts.yml
```

Then restart Prometheus with `docker restart stockflow-stf38-prometheus-1`. Grafana reloads the dashboard by itself in 30 seconds.
It cannot be saved from the browser: change `infrastructure/observability/grafana/dashboards/stockflow-platform.json`.

## Stop without deleting data

Only Prometheus and Grafana:

```powershell
docker stop stockflow-stf38-grafana-1 stockflow-stf38-prometheus-1
```

The whole local stack:

```powershell
docker compose -p stockflow-stf38 stop
```

Metrics stay in the `prometheus-data` volume for 7 days. Do not use `down -v`: it deletes the databases too.

To go back to a stack without metrics, stop Prometheus and Grafana and run the script without `-WithObservability`.
It recreates the services that it starts without the metrics endpoint. If Prometheus is still running, it reports them as down.
