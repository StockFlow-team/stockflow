"""Follow two products from stock movements to their restocking suggestions."""
import argparse
import os
import uuid

from alerts import wait_for
from identity import account, request, require

REPLENISHMENT = 8088
BASE = "/api/v1/replenishment"


def run(catalog, inventory, legacy):
    token, _ = account()
    require(request(REPLENISHMENT, BASE + "/settings", 200, token=token) == {"targetStock": 20},
            "Unexpected default target")

    def product():
        return request(catalog, "/api/v1/products", 201, token=token, body={
            "sku": "STF49-" + uuid.uuid4().hex[:12].upper(),
            "name": "STF-49 local demonstration", "category": "Demo",
        })["id"]

    def move(product_id, kind, quantity):
        request(inventory, "/api/v1/inventory/movements", 201, token=token, body={
            "movementId": str(uuid.uuid4()), "productId": product_id, "type": kind, "quantity": quantity,
        })

    def suggestion(product_id, status, quantity, units):
        """Wait until the only suggestion of the product has these values."""
        def check():
            found = request(REPLENISHMENT, f"{BASE}/suggestions?productId={product_id}", 200, token=token)
            require(len(found) < 2, "Expected at most one suggestion")
            return [s for s in found if (s["status"], s["quantity"], s["suggestedUnits"]) == (status, quantity, units)]
        return wait_for(check, f"A {status} suggestion of {units} units")[0]

    first = product()
    move(first, "IN", 20)
    move(first, "OUT", 15)
    opened = suggestion(first, "PENDING", 5, 15)
    require((opened["threshold"], opened["targetStock"], opened["productName"])
            == (10, 20, "STF-49 local demonstration"), "Unexpected suggestion")
    move(first, "OUT", 2)
    require(suggestion(first, "PENDING", 3, 17)["id"] == opened["id"], "Expected the same suggestion")
    target = f"{BASE}/targets/{first}"
    request(REPLENISHMENT, target, 200, token=token, method="PUT", body={"targetStock": 30})
    require(suggestion(first, "PENDING", 3, 27)["id"] == opened["id"], "Expected the same suggestion")
    print("One suggestion followed the stock and the target: 15, 17 and 27 units")

    path = f"{BASE}/suggestions/{opened['id']}"
    accepted = request(REPLENISHMENT, path + "/accept", 200, token=token, method="POST")
    require(accepted["status"] == "ACCEPTED" and accepted["suggestedUnits"] == 27
            and accepted["decidedAt"] and accepted["decidedBy"], "Unexpected acceptance")
    require(request(REPLENISHMENT, path + "/accept", 200, token=token, method="POST") == accepted,
            "Repeating the acceptance changed the suggestion")
    request(REPLENISHMENT, path + "/dismiss", 409, token=token, method="POST")
    require(request(REPLENISHMENT, path, 200, token=token) == accepted, "The accepted suggestion changed")
    print("Accepted once. Repeating it changed nothing, and it can no longer be dismissed")

    second = product()
    move(second, "IN", 20)
    move(second, "OUT", 15)
    pending = suggestion(second, "PENDING", 5, 15)

    def closed():
        return request(REPLENISHMENT, f"{BASE}/suggestions?status=CLOSED", 200, token=token)

    move(second, "IN", 20)
    recovered, = wait_for(closed, "The closing of the suggestion")
    require(recovered["id"] == pending["id"] and recovered["closedAt"] and not recovered["decidedAt"],
            "Unexpected closed suggestion")
    print("The pending suggestion of the second product closed when its stock recovered")

    other, _ = account()
    for collection in ("/suggestions", "/targets"):
        require(request(REPLENISHMENT, BASE + collection, 200, token=other) == [], "Tenant isolation failed")
    request(REPLENISHMENT, path, 404, token=other)
    request(REPLENISHMENT, path + "/accept", 404, token=other, method="POST")

    if legacy:
        for forbidden in ("/settings", "/targets", "/suggestions"):
            request(REPLENISHMENT, BASE + forbidden, 403, token=legacy)
        request(REPLENISHMENT, target, 403, token=legacy, method="PUT", body={"targetStock": 30})
        request(REPLENISHMENT, path + "/accept", 403, token=legacy, method="POST")
    else:
        print("Skipped: CI_READ_TOKEN is not set, so a token without replenishment scopes was not checked.")
    print("Suggestions, decisions, targets and tenant isolation confirmed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local Compose ports")
    ports = (18081, 18082) if parser.parse_args().isolated else (8081, 8082)
    run(*ports, os.environ.get("CI_READ_TOKEN"))
