"""Check the metrics of the eight services, the alert rules, the dashboard and that the gateway hides the metrics."""
import argparse
from http.client import HTTPConnection

from alerts import wait_for
from identity import request, require

SERVICES = {"product-catalog", "inventory-management", "identity-management", "expiration-management",
            "monitoring-management", "alert-management", "notification-management", "replenishment-management"}
RULES = {"StockFlowServiceDown", "StockFlowHighErrorRate"}
GATEWAY_PREFIXES = ("catalog", "inventory", "identity", "expiration", "monitoring", "alerts", "notifications",
                    "replenishment")
IDENTITY = 8083
METRICS = "/actuator/prometheus"


def fetch(port, path):
    """Return the status and the text, because neither metrics nor the web application are JSON."""
    connection = HTTPConnection("127.0.0.1", port, timeout=15)
    try:
        connection.request("GET", path)
        response = connection.getresponse()
        print(f"GET {path} -> {response.status}")
        return response.status, response.read().decode()
    finally:
        connection.close()


def has_metrics(text):
    return "# TYPE " in text or "jvm_memory" in text


def check_prometheus(port):
    def targets():
        found = request(port, "/api/v1/targets?state=active", 200)["data"]["activeTargets"]
        return {target["labels"]["service"]: target["health"] for target in found} == dict.fromkeys(SERVICES, "up")

    wait_for(targets, "The eight targets being UP")

    def rules():
        groups = request(port, "/api/v1/rules?type=alert", 200)["data"]["groups"]
        # A rule is "unknown" until its first evaluation.
        return {rule["name"]: rule["health"] for group in groups for rule in group["rules"]} == dict.fromkeys(RULES, "ok")

    wait_for(rules, "The evaluation of both alert rules without errors")
    print("The eight targets are UP and both alert rules work")


def check_grafana(port):
    """Every request here is anonymous, as the one of any viewer."""
    def dashboard():
        found = request(port, "/api/search?query=StockFlow%20Platform", 200)
        return [item for item in found if item["uid"] == "stockflow-platform"]

    wait_for(dashboard, "The loading of the dashboard")
    panels = request(port, "/api/dashboards/uid/stockflow-platform", 200)["dashboard"]["panels"]
    sources = {target["datasource"]["uid"] for panel in panels for target in panel["targets"]}
    require(sources == {"stockflow-prometheus"}, "Unexpected data source")
    source = request(port, "/api/datasources/uid/stockflow-prometheus", 200)
    require(source["type"] == "prometheus" and source["readOnly"], "The data source is not the provisioned one")
    for panel in panels:
        # An empty result is valid. An invalid query is not.
        queries = [{**target, "intervalMs": 15000, "maxDataPoints": 500} for target in panel["targets"]]
        results = request(port, "/api/ds/query", 200, body={"queries": queries, "from": "now-15m", "to": "now"})["results"]
        require(len(results) == len(queries) and not any(result.get("error") for result in results.values()),
                f"The panel {panel['title']} failed")
    request(port, "/api/admin/settings", 403)
    print(f"The {len(panels)} panels of the dashboard can query the data source, and a viewer is not an administrator")


def check_gateway(port):
    require(has_metrics(fetch(IDENTITY, METRICS)[1]), "The metrics of Identity are not recognized")

    # Caddy answers any unknown page with the web application and status 200.
    status, text = fetch(port, METRICS)
    require(status == 200 and "<html" in text and not has_metrics(text), "Expected the web application")
    for prefix in GATEWAY_PREFIXES:
        # The last two try to leave the prefix.
        for path in (METRICS, "/../.." + METRICS, "/..%2f..%2f.." + METRICS):
            status, text = fetch(port, f"/api/{prefix}{path}")
            # A 5xx would only mean that the service was not reached.
            require(status < 500 and not has_metrics(text), "The gateway returned metrics or could not reach a service")
    print("The gateway never returns metrics")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local stack, which has no gateway")
    parser.add_argument("--gateway", type=int, help="Gateway port. Default: 8080, or no check with --isolated")
    parser.add_argument("--prometheus", type=int, default=9090)
    parser.add_argument("--grafana", type=int, default=3000)
    options = parser.parse_args()
    check_prometheus(options.prometheus)
    check_grafana(options.grafana)
    gateway = options.gateway or (None if options.isolated else 8080)
    if gateway:
        check_gateway(gateway)
    else:
        print("Skipped: the isolated stack has no gateway, so its routes were not checked. Use --gateway to do it.")
    print("Metrics, alert rules and dashboard confirmed.")
