
import json
import os
import uuid
import urllib.request
import urllib.error


BASE = os.environ["STOCKFLOW_BASE_URL"]
TOKEN = os.environ["CI_ACCESS_TOKEN"]
READ_TOKEN = os.environ["CI_READ_TOKEN"]
OTHER_TOKEN = os.environ["CI_OTHER_TOKEN"]


def request(method, path, token=None, body=None):
    headers = {"Accept": "application/json"}

    if token:
        headers["Authorization"] = f"Bearer {token}"

    data = None

    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()

    req = urllib.request.Request(
        BASE + path,
        data=data,
        headers=headers,
        method=method,
    )

    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            raw = response.read()

            return (
                response.status,
                json.loads(raw) if raw else None,
            )

    except urllib.error.HTTPError as error:
        return error.code, None


def expect_status(name, response, *expected):
    status, body = response

    if status not in expected:
        raise AssertionError(
            f"{name}: expected {expected}, received {status}"
        )

    print(f"PASS: {name} - HTTP {status}", flush=True)
    return body


def collection(value):
    if isinstance(value, list):
        return value

    if isinstance(value, dict):
        for key in ("items", "content", "data", "products"):
            if isinstance(value.get(key), list):
                return value[key]

    raise AssertionError("Invalid collection response")


# Authentication

expect_status(
    "Unauthenticated catalog access",
    request("GET", "/api/catalog/products"),
    401,
)

expect_status(
    "Unauthenticated inventory access",
    request("GET", "/api/inventory/items"),
    401,
)

expect_status(
    "Invalid JWT rejected",
    request("GET", "/api/catalog/products", "invalid"),
    401,
)


# Product Catalog

product_body = {
    "sku": "CI-" + uuid.uuid4().hex[:12],
    "name": "CI Test Product",
    "description": "Automated quality validation",
    "category": "Testing",
}

expect_status(
    "Read-only token cannot create products",
    request(
        "POST",
        "/api/catalog/products",
        READ_TOKEN,
        product_body,
    ),
    403,
)

product = expect_status(
    "Product creation",
    request(
        "POST",
        "/api/catalog/products",
        TOKEN,
        product_body,
    ),
    201,
)

product_id = product["id"]

expect_status(
    "Product retrieval",
    request(
        "GET",
        f"/api/catalog/products/{product_id}",
        TOKEN,
    ),
    200,
)


# Tenant isolation

expect_status(
    "Cross-tenant product access denied",
    request(
        "GET",
        f"/api/catalog/products/{product_id}",
        OTHER_TOKEN,
    ),
    403, 404,
)


# Inventory Management

def movement(kind, quantity):
    return {
        "movementId": str(uuid.uuid4()),
        "productId": product_id,
        "type": kind,
        "quantity": quantity,
    }


path = "/api/inventory/movements"

expect_status(
    "Read-only inventory writes rejected",
    request("POST", path, READ_TOKEN, movement("IN", 20)),
    403,
)

expect_status(
    "Invalid negative quantity rejected",
    request("POST", path, TOKEN, movement("IN", -1)),
    400,
)

entry = movement("IN", 20)

expect_status(
    "Stock entry",
    request("POST", path, TOKEN, entry),
    201,
)

expect_status(
    "Idempotent movement replay",
    request("POST", path, TOKEN, entry),
    200, 201,
)


def stock_quantity():
    item = expect_status(
        "Inventory retrieval",
        request(
            "GET",
            f"/api/inventory/items/{product_id}",
            TOKEN,
        ),
        200,
    )
    return item["quantity"]


assert stock_quantity() == 20, "Movement replay duplicated stock"

expect_status(
    "Stock withdrawal",
    request("POST", path, TOKEN, movement("OUT", 15)),
    201,
)

assert stock_quantity() == 5, "Incorrect inventory balance"

expect_status(
    "Overselling rejected",
    request("POST", path, TOKEN, movement("OUT", 10)),
    409,
)

assert stock_quantity() == 5, "Stock changed after rejected request"


# Low stock detection

items = collection(
    expect_status(
        "Low stock query",
        request(
            "GET",
            "/api/inventory/items?maxQuantity=10",
            TOKEN,
        ),
        200,
    )
)

assert any(
    item["productId"] == product_id and item["quantity"] == 5
    for item in items
), "Low stock product not found"


# Cross-tenant inventory isolation

other_items = collection(
    expect_status(
        "Second tenant inventory query",
        request("GET", "/api/inventory/items", OTHER_TOKEN),
        200,
    )
)

assert not any(
    item["productId"] == product_id
    for item in other_items
), "Inventory tenant isolation violation"

print("PASS: All functional and authorization checks.")
