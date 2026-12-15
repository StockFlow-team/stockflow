"""Four-service loopback check. The legacy token must lack expiration scopes."""
import os
import uuid
from datetime import date, timedelta

from identity import account, request, require


def run(catalog, inventory, legacy):
    batches = "/api/v1/batches"
    summary = "/api/v1/expiration/summary"
    settings = "/api/v1/expiration/settings"
    token, tenant = account()
    product = request(catalog, "/api/v1/products", 201, token=token, body={
        "sku": "STF39-" + uuid.uuid4().hex[:12].upper(),
        "name": "STF-39 local demonstration", "category": "Demo",
    })
    product_id = product["id"]
    item = f"/api/v1/inventory/items/{product_id}"
    request(inventory, "/api/v1/inventory/movements", 201, token=token, body={
        "movementId": str(uuid.uuid4()), "productId": product_id,
        "type": "IN", "quantity": 20,
    })
    before = request(inventory, item, 200, token=token)["quantity"]
    require(before == 20, "Unexpected initial stock")

    days = request(8084, settings, 200, token=token)["warningDays"]
    require(days == 7, "Unexpected default threshold")
    today = date.fromisoformat(request(8084, summary, 200, token=token)["asOf"])
    ids = []
    for offset, status in ((-1, "EXPIRED"), (days, "EXPIRING_SOON"), (days + 1, "VALID")):
        body = {"productId": product_id, "batchCode": "stf39-" + status.lower(),
                "expiresOn": (today + timedelta(days=offset)).isoformat()}
        batch = request(8084, batches, 201, token=token, body=body)
        require(batch["status"] == status and batch["tenantId"] == tenant, "Incorrect batch classification")
        ids.append(batch["id"])
        print(batch["batchCode"], batch["expiresOn"], status)

    counts = request(8084, summary, 200, token=token)
    require(counts == {"asOf": today.isoformat(), "warningDays": days, "expired": 1, "expiresToday": 0,
                       "expiringSoon": 1, "valid": 1, "closed": 0}, "Unexpected batch counts")
    print("Summary", counts)
    closed = request(8084, f"{batches}/{ids[0]}/close", 200, token=token, body={})
    require(closed["status"] == "CLOSED", "Batch did not close")
    updated = request(8084, summary, 200, token=token)
    require(updated == {**counts, "expired": 0, "closed": 1}, "Closed batch counted twice")
    print("After closing", updated)

    other, other_tenant = account()
    require(tenant != other_tenant, "Tenant reuse")
    request(8084, f"{batches}/{ids[0]}", 404, token=other)
    request(8084, batches, 404, token=other, body=body)
    request(8084, batches, 403, token=legacy)
    request(8084, batches, 403, token=legacy, body=body)
    after = request(inventory, item, 200, token=token)["quantity"]
    require(after == before, "Expiration changed inventory")
    print(f"Inventory quantity before and after: {before} / {after}")


if __name__ == "__main__":
    run(8081, 8082, os.environ["CI_READ_TOKEN"])
