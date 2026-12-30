"""Exercise locally issued credentials against the three loopback services."""
import argparse
import json
import secrets
import uuid
from http.client import HTTPConnection


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def request(port, path, expected, *, body=None, token=None, method=None):
    method = method or ("GET" if body is None else "POST")
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if body is not None:
        headers["Content-Type"] = "application/json"
    connection = HTTPConnection("127.0.0.1", port, timeout=15)
    try:
        connection.request(method, path, json.dumps(body) if body is not None else None, headers)
        response = connection.getresponse()
        print(f"{method} {path} -> {response.status}")
        require(response.status == expected, f"Expected HTTP {expected}")
        data = response.read()
        return json.loads(data) if data and expected < 300 else None
    finally:
        connection.close()


def account():
    credentials = {
        "email": f"stf38-{uuid.uuid4().hex}@example.invalid",
        "password": secrets.token_urlsafe(32),
    }
    profile = request(8083, "/api/v1/auth/register", 201,
                      body={**credentials, "displayName": "STF-38 local demo"})
    session = request(8083, "/api/v1/auth/login", 200, body=credentials)
    token = session["accessToken"]
    require(session["tokenType"] == "Bearer" and 0 < session["expiresIn"] <= 3600, "Invalid token metadata")
    require(request(8083, "/api/v1/auth/me", 200, token=token) == profile, "Unexpected profile")
    require(profile["role"] == "OWNER", "Unexpected initial role")
    return token, profile["tenantId"]


def run(catalog, inventory):
    token, tenant = account()
    products = "/api/v1/products"
    items = "/api/v1/inventory/items"
    request(catalog, products, 200, token=token)
    product = request(catalog, products, 201, token=token, body={
        "sku": "STF38-" + uuid.uuid4().hex[:12].upper(),
        "name": "STF-38 demonstration product",
        "description": "Local integration check",
        "category": "Demo",
    })
    require(product["tenantId"] == tenant, "Unexpected catalog tenant")
    product_id = product["id"]
    for kind, quantity, expected in (("IN", 20, 20), ("OUT", 15, 5)):
        movement = request(inventory, "/api/v1/inventory/movements", 201, token=token, body={
            "movementId": str(uuid.uuid4()), "productId": product_id,
            "type": kind, "quantity": quantity,
        })
        require(movement["tenantId"] == tenant and movement["quantityAfter"] == expected, "Unexpected movement")
        print(f"{kind} {quantity} -> {expected}")
    stock = request(inventory, f"{items}/{product_id}", 200, token=token)
    require(stock["quantity"] == 5, "Unexpected final quantity")

    # Change one signature byte without changing any claims.
    unsigned, signature = token.rsplit(".", 1)
    invalid = unsigned + "." + ("A" if signature[0] != "A" else "B") + signature[1:]
    for port, path in ((8083, "/api/v1/auth/me"), (catalog, products), (inventory, items)):
        request(port, path, 401, token=invalid)

    other, other_tenant = account()
    require(other_tenant != tenant, "Tenant reuse detected")
    request(catalog, f"{products}/{product_id}", 404, token=other)
    request(inventory, f"{items}/{product_id}", 404, token=other)
    print("Stock = 5. Invalid signatures rejected and tenant isolation confirmed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--isolated", action="store_true", help="Use the STF-38 local Compose ports")
    args = parser.parse_args()
    run(18081, 18082) if args.isolated else run(8081, 8082)
