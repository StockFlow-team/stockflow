"""Follow one product from stock movements to the alert that its low stock opens."""
import argparse
import os
import time
import uuid

from identity import account, request, require

ALERTS = 8086
BASE = "/api/v1/alerts"


def wait_for(check, what):
    """Events arrive through Kafka, so poll until the expected state is visible."""
    deadline = time.monotonic() + 30
    while True:
        found = check()
        if found:
            return found
        require(time.monotonic() < deadline, f"{what} did not happen within 30 seconds")
        time.sleep(1)


def run(catalog, inventory, legacy):
    token, _ = account()
    product_id = request(catalog, "/api/v1/products", 201, token=token, body={
        "sku": "STF44-" + uuid.uuid4().hex[:12].upper(),
        "name": "STF-44 local demonstration", "category": "Demo",
    })["id"]

    def move(kind, quantity):
        request(inventory, "/api/v1/inventory/movements", 201, token=token, body={
            "movementId": str(uuid.uuid4()), "productId": product_id, "type": kind, "quantity": quantity,
        })

    def alerts(query=""):
        return request(ALERTS, f"{BASE}?productId={product_id}{query}", 200, token=token)

    # The event of this movement precedes the next one, so any alert that it opened would show quantity 20.
    move("IN", 20)
    move("OUT", 15)
    opened = wait_for(alerts, "The low-stock alert")
    require(len(opened) == 1, "Expected exactly one alert")
    alert = opened[0]
    require((alert["condition"], alert["status"], alert["quantity"], alert["threshold"])
            == ("LOW_STOCK", "OPEN", 5, 10), "Unexpected alert")
    print("IN 20 opened no alert, OUT 15 opened one with quantity 5 and threshold 10")

    path = f"{BASE}/{alert['id']}"
    acknowledged = request(ALERTS, path + "/acknowledge", 200, token=token, method="POST")
    require(acknowledged["status"] == "ACKNOWLEDGED" and acknowledged["acknowledgedAt"]
            and acknowledged["acknowledgedBy"], "Unexpected acknowledgement")
    require(request(ALERTS, path + "/acknowledge", 200, token=token, method="POST") == acknowledged,
            "Repeating the acknowledgement changed the alert")
    print("Acknowledged once, and repeating it changed nothing")

    move("IN", 20)
    resolved = wait_for(lambda: alerts("&status=RESOLVED"), "The resolution")
    require(resolved == [request(ALERTS, path, 200, token=token)] and resolved[0]["resolvedAt"]
            and resolved[0]["acknowledgedBy"] == acknowledged["acknowledgedBy"], "Unexpected resolution")
    request(ALERTS, path + "/acknowledge", 409, token=token, method="POST")
    require(request(ALERTS, BASE + "/summary", 200, token=token)
            == {"open": 0, "acknowledged": 0, "resolved": 1}, "Unexpected summary")
    print("IN 20 resolved the alert, which can no longer be acknowledged")

    other, _ = account()
    require(request(ALERTS, BASE, 200, token=other) == [], "Tenant isolation failed")
    require(request(ALERTS, BASE + "/summary", 200, token=other)
            == {"open": 0, "acknowledged": 0, "resolved": 0}, "Tenant isolation failed")
    request(ALERTS, path, 404, token=other)
    request(ALERTS, path + "/acknowledge", 404, token=other, method="POST")

    if legacy:
        request(ALERTS, BASE, 403, token=legacy)
        request(ALERTS, path + "/acknowledge", 403, token=legacy, method="POST")
    else:
        print("Skipped: CI_READ_TOKEN is not set, so a token without alert scopes was not checked.")
    print("Alert life cycle, summary and tenant isolation confirmed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local Compose ports")
    ports = (18081, 18082) if parser.parse_args().isolated else (8081, 8082)
    run(*ports, os.environ.get("CI_READ_TOKEN"))
