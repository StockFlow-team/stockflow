"""Follow one product through the whole platform, using only its public address.

  python smoke.py --url https://example.execute-api.us-east-1.amazonaws.com

It registers a new user, and with it a new tenant, so it never touches the data of anyone else.
Every wait has a limit. The user and the product stay in the environment.
"""
import argparse
import json
import re
import secrets
import time
import urllib.error
import urllib.request
import uuid

from common import Failure, main, require

EVENT_SECONDS = 90
RETRY_SECONDS = 60


class Platform:
    def __init__(self, url):
        self.url, self.token = url.rstrip("/"), None

    def send(self, method, path, body=None):
        headers = {"Accept": "application/json, text/html"}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if body is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.url + path, json.dumps(body).encode() if body is not None else None, headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return response.status, response.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as error:
            return error.code, error.read().decode("utf-8", "replace")
        except (urllib.error.URLError, TimeoutError) as error:
            return 0, str(error)

    def call(self, method, path, expected, body=None):
        """Send a request. Too many requests and a service that is starting deserve another attempt."""
        deadline = time.monotonic() + RETRY_SECONDS
        while True:
            status, text = self.send(method, path, body)
            if status == expected:
                return json.loads(text) if text.startswith(("{", "[")) else text
            # A write repeats only if no service received it. A lost connection leaves that in doubt.
            again = (0, 429, 502, 503, 504) if method == "GET" else (429, 503)
            require(status in again and time.monotonic() < deadline,
                    f"{method} {path} answered {status}, not {expected}: {text[:200]}")
            time.sleep(3)


def wait_for(description, check):
    started = time.monotonic()
    while True:
        found = check()
        if found:
            print(f"PASS {description}, after {time.monotonic() - started:.0f} seconds")
            return found
        require(time.monotonic() - started < EVENT_SECONDS, f"{description}: nothing after {EVENT_SECONDS} seconds.")
        time.sleep(3)


def follow(platform):
    page = platform.call("GET", "/", 200)
    script = re.search(r'src="(/assets/[^"]+\.js)"', page)
    require(script, "The page has no application script. Was the web published?")
    platform.call("GET", script[1], 200)
    print("PASS the web application and its script")

    status, text = platform.send("GET", "/actuator/health")
    require(not (status == 200 and '"status"' in text), "The internal health address is public.")
    platform.call("GET", "/api/alerts", 401)
    print("PASS internal addresses are closed and the APIs need a session")

    account = {"email": f"smoke-{uuid.uuid4().hex}@example.invalid", "password": secrets.token_urlsafe(24)}
    profile = platform.call("POST", "/api/identity/register", 201, {**account, "displayName": "Smoke test"})
    platform.token = platform.call("POST", "/api/identity/login", 200, account)["accessToken"]
    require(platform.call("GET", "/api/identity/me", 200) == profile, "The profile is not the registered one.")
    print(f"PASS registration and login, tenant {profile['tenantId']}")

    platform.call("PUT", "/api/notifications/settings", 200, {"recipientEmail": "smoke@example.com", "enabled": True})
    product = platform.call("POST", "/api/catalog/products", 201, {
        "sku": "SMOKE-" + uuid.uuid4().hex[:12].upper(), "name": "Smoke test product", "category": "Test"})["id"]
    for kind, quantity, after in (("IN", 20, 20), ("OUT", 15, 5)):
        movement = platform.call("POST", "/api/inventory/movements", 201, {
            "movementId": str(uuid.uuid4()), "productId": product, "type": kind, "quantity": quantity})
        require(movement["quantityAfter"] == after, f"Unexpected stock: {movement['quantityAfter']}")
    print("PASS a product with 20 units and then 5")

    def mine(path):
        return [item for item in platform.call("GET", path, 200) if item["productId"] == product]

    alert, = wait_for("low stock opens an alert", lambda: mine("/api/alerts"))
    require((alert["status"], alert["quantity"]) == ("OPEN", 5), f"Unexpected alert: {alert['status']}")
    suggestion, = wait_for("low stock suggests a replenishment", lambda: mine("/api/replenishment/suggestions"))
    require((suggestion["status"], suggestion["suggestedUnits"]) == ("PENDING", 15), "Unexpected suggestion.")
    delivery, = wait_for("the alert sends an email", lambda: [
        item for item in mine("/api/notifications") if item["status"] != "PENDING"])
    require(delivery["status"] == "SENT", f"The email ended as {delivery['status']}: {delivery.get('lastError')}")

    platform.call("PUT", f"/api/monitoring/rules/{product}", 200, {"lowStockThreshold": 3})
    require(platform.call("DELETE", f"/api/monitoring/rules/{product}", 204) == "", "DELETE returned content.")
    print("PASS a rule is saved and deleted")


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--url", required=True, help="public address: terraform output -raw web_url")
    url = parser.parse_args().url
    if not re.fullmatch(r"https://[a-z0-9.-]+/?|http://(127\.0\.0\.1|localhost)(:\d+)?/?", url):
        raise Failure("Use the HTTPS address of the environment. Plain HTTP is only for this computer.")
    follow(Platform(url))
    print("The platform works from end to end.")


if __name__ == "__main__":
    main(run)
