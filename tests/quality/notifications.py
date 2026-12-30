"""Follow one product from stock movements to the email about its low stock."""
import argparse
import os
import time
import uuid

from alerts import wait_for
from identity import account, request, require

NOTIFICATIONS = 8087
BASE = "/api/v1/notifications"
SETTINGS = BASE + "/settings"


def run(catalog, inventory, mailpit, legacy):
    token, _ = account()
    silent, _ = account()
    recipient = f"stf45-{uuid.uuid4().hex}@example.com"
    # Not ASCII on purpose.
    name = "STF-45 café " + uuid.uuid4().hex[:8]

    def low_stock(owner):
        """Create a product with stock 20 and take out 15."""
        product_id = request(catalog, "/api/v1/products", 201, token=owner, body={
            "sku": "STF45-" + uuid.uuid4().hex[:12].upper(), "name": name, "category": "Demo",
        })["id"]
        for kind, quantity in (("IN", 20), ("OUT", 15)):
            request(inventory, "/api/v1/inventory/movements", 201, token=owner, body={
                "movementId": str(uuid.uuid4()), "productId": product_id, "type": kind, "quantity": quantity,
            })
        return product_id

    def finished(owner):
        deliveries = request(NOTIFICATIONS, BASE, 200, token=owner)
        return [delivery for delivery in deliveries if delivery["status"] != "PENDING"]

    def emails(query):
        return request(mailpit, "/api/v1/search?query=" + query, 200)["messages"]

    require(request(NOTIFICATIONS, SETTINGS, 200, token=token)
            == {"recipientEmail": None, "enabled": False, "updatedAt": None}, "Unexpected initial settings")
    request(NOTIFICATIONS, SETTINGS, 400, token=token, method="PUT", body={"recipientEmail": None, "enabled": True})
    settings = request(NOTIFICATIONS, SETTINGS, 200, token=token, method="PUT",
                       body={"recipientEmail": recipient, "enabled": True})
    require(request(NOTIFICATIONS, SETTINGS, 200, token=token) == settings
            and settings["recipientEmail"] == recipient and settings["enabled"], "Unexpected settings")

    # The tenant without settings goes first, so its email would arrive before the expected one.
    silent_product = low_stock(silent)
    skipped = wait_for(lambda: finished(silent), "The skipped notification")
    require([(d["productId"], d["status"], d["attempts"], d["recipientEmail"]) for d in skipped]
            == [(silent_product, "SKIPPED", 0, None)], "Unexpected result without settings")

    product_id = low_stock(token)
    delivery, = wait_for(lambda: finished(token), "The notification")
    require((delivery["productId"], delivery["productName"], delivery["quantity"], delivery["threshold"],
             delivery["recipientEmail"], delivery["status"], delivery["lastError"])
            == (product_id, name, 5, 10, recipient, "SENT", None) and delivery["sentAt"], "Unexpected delivery")

    found = emails("addressed:" + recipient)
    require(len(found) == 1 and found[0]["Subject"] == "StockFlow low stock: " + name, "Expected exactly one email")
    require(found[0]["MessageID"].startswith(delivery["id"] + "@"), "Unexpected Message-ID")
    lines = request(mailpit, "/api/v1/message/" + found[0]["ID"], 200)["Text"].splitlines()
    require({"Product: " + name, "SKU: " + delivery["productSku"], "Quantity: 5", "Threshold: 10"} <= set(lines),
            "Unexpected email body")
    require(emails(silent_product) == [], "A tenant without settings got an email")
    print("One email with the product name, quantity 5 and threshold 10. None for the tenant without settings")

    path = f"{BASE}/{delivery['id']}"
    require(request(NOTIFICATIONS, path, 200, token=token) == delivery, "Unexpected notification")
    require(request(NOTIFICATIONS, BASE + "?status=SKIPPED", 200, token=token) == [], "Unexpected status filter")
    request(NOTIFICATIONS, path, 404, token=silent)
    require(request(NOTIFICATIONS, SETTINGS, 200, token=silent)["recipientEmail"] is None, "Tenant isolation failed")

    if legacy:
        for forbidden in (BASE, path, SETTINGS):
            request(NOTIFICATIONS, forbidden, 403, token=legacy)
        request(NOTIFICATIONS, SETTINGS, 403, token=legacy, method="PUT",
                body={"recipientEmail": recipient, "enabled": True})
    else:
        print("Skipped: CI_READ_TOKEN is not set, so a token without notification scopes was not checked.")
    print("Notification settings, delivery and tenant isolation confirmed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local Compose ports")
    ports = (18081, 18082, 18025) if parser.parse_args().isolated else (8081, 8082, 8025)
    run(*ports, os.environ.get("CI_READ_TOKEN"))
