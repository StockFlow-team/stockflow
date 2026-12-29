"""Follow one product from stock movements to its low-stock state in Monitoring."""
import argparse
import os
import time
import uuid

from identity import account, request, require

MONITORING = 8085
BASE = "/api/v1/monitoring"


def wait_for(token, product_id, quantity):
    """Stock arrives through Kafka, so poll until the expected quantity is known."""
    deadline = time.monotonic() + 30
    while True:
        for product in request(MONITORING, BASE + "/products", 200, token=token):
            if product["productId"] == product_id and product["quantity"] == quantity:
                return product
        require(time.monotonic() < deadline, f"Quantity {quantity} did not arrive within 30 seconds")
        time.sleep(1)


def run(catalog, inventory, legacy):
    token, _ = account()
    require(request(MONITORING, BASE + "/settings", 200, token=token) == {"lowStockThreshold": 10},
            "Unexpected default threshold")
    product_id = request(catalog, "/api/v1/products", 201, token=token, body={
        "sku": "STF43-" + uuid.uuid4().hex[:12].upper(),
        "name": "STF-43 local demonstration", "category": "Demo",
    })["id"]

    def move(kind, quantity):
        request(inventory, "/api/v1/inventory/movements", 201, token=token, body={
            "movementId": str(uuid.uuid4()), "productId": product_id, "type": kind, "quantity": quantity,
        })

    def check(product, low, threshold):
        require(product["lowStock"] is low and product["lowStockThreshold"] == threshold, "Unexpected low-stock state")
        print(f"quantity {product['quantity']}, threshold {threshold} -> {'low' if low else 'not low'}")

    move("IN", 20)
    check(wait_for(token, product_id, 20), False, 10)
    move("OUT", 15)
    check(wait_for(token, product_id, 5), True, 10)

    rule = f"{BASE}/rules/{product_id}"
    request(MONITORING, rule, 200, token=token, method="PUT", body={"lowStockThreshold": 3})
    check(wait_for(token, product_id, 5), False, 3)
    request(MONITORING, rule, 204, token=token, method="DELETE")
    check(wait_for(token, product_id, 5), True, 10)

    other, _ = account()
    for path in ("/products", "/rules"):
        require(request(MONITORING, BASE + path, 200, token=other) == [], "Tenant isolation failed")

    if legacy:
        request(MONITORING, BASE + "/products", 403, token=legacy)
        request(MONITORING, rule, 403, token=legacy, method="PUT", body={"lowStockThreshold": 3})
    else:
        print("Skipped: CI_READ_TOKEN is not set, so a token without monitoring scopes was not checked.")
    print("Low-stock crossings, product rules and tenant isolation confirmed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local Compose ports")
    ports = (18081, 18082) if parser.parse_args().isolated else (8081, 8082)
    run(*ports, os.environ.get("CI_READ_TOKEN"))
