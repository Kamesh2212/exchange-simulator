#!/usr/bin/env python3
"""
End-to-end smoke test for the local exchange stack (docker compose up).

Flow:  instrument -> two traders (buyer with cash, seller with shares)
       -> seller posts a LIMIT SELL, buyer sends a crossing LIMIT BUY
       -> order-service sends both over FIX -> exchange matches -> fills come back
       -> portfolios are updated.

Standard library only:  python scripts/smoke_test.py
Safe to re-run: it reuses the instrument/portfolios if they already exist.
"""
import json
import sys
import time
import urllib.error
import urllib.request

INSTRUMENT = "http://localhost:8081"
ORDERS = "http://localhost:8084"
PORTFOLIO = "http://localhost:8085"
MARKET = "http://localhost:8087"

BUYER = "11111111-1111-1111-1111-111111111111"
SELLER = "22222222-2222-2222-2222-222222222222"
SYMBOL = "AAPL"
PRICE = 190
QTY = 10


def call(method, url, body=None, ok=(200, 201)):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        raw = e.read()
        payload = json.loads(raw) if raw else None
        if e.code in ok:
            return e.code, payload
        return e.code, payload
    except urllib.error.URLError as e:
        sys.exit(f"cannot reach {url}: {e.reason}  (is `docker compose up` running?)")


def step(msg):
    print(f"\n== {msg}")


def ensure_instrument():
    status, body = call("GET", f"{INSTRUMENT}/api/instruments/symbol/{SYMBOL}")
    if status == 200:
        return body["id"]
    status, body = call("POST", f"{INSTRUMENT}/api/instruments", {
        "symbol": SYMBOL, "name": "Apple Inc", "instrumentType": "STOCK",
        "exchange": "LSE", "currency": "GBP"})
    assert status in (200, 201), f"create instrument failed: {status} {body}"
    return body["id"]


def ensure_portfolio(user_id):
    status, body = call("GET", f"{PORTFOLIO}/api/portfolio/{user_id}")
    if status == 200:
        return body
    status, body = call("POST", f"{PORTFOLIO}/api/portfolio", {"userId": user_id})
    assert status in (200, 201), f"create portfolio failed: {status} {body}"
    return body


def place(user, portfolio_id, instrument_id, side, price, qty):
    # order-service resolves services via Eureka; right after startup its
    # cache can be empty for ~30s, so retry a few times on 5xx.
    for attempt in range(12):
        status, body = call("POST", f"{ORDERS}/api/orders", {
            "userId": user, "portfolioId": portfolio_id, "instrumentId": instrument_id,
            "symbol": SYMBOL, "orderType": "LIMIT", "side": side,
            "price": price, "quantity": qty})
        if status in (200, 201):
            return body
        if status < 500:
            sys.exit(f"{side} order rejected: {status} {body}")
        print(f"   order-service not ready yet ({status}), retrying in 5s...")
        time.sleep(5)
    sys.exit("order-service kept failing; check `docker logs order-service`")


def wait_for_final(order_id, timeout=15):
    deadline = time.time() + timeout
    while time.time() < deadline:
        _, o = call("GET", f"{ORDERS}/api/orders/{order_id}")
        if o and o.get("status") in ("FILLED", "FAILED", "CANCELLED"):
            return o
        time.sleep(0.5)
    return o


def wait_for_stack(timeout=180):
    """Block until every service's /actuator/health reports UP."""
    services = {"instrument": INSTRUMENT, "exchange": "http://localhost:8083",
                "orders": ORDERS, "portfolio": PORTFOLIO, "market-data": MARKET}
    pending = dict(services)
    deadline = time.time() + timeout
    while pending and time.time() < deadline:
        for name, base in list(pending.items()):
            try:
                with urllib.request.urlopen(f"{base}/actuator/health", timeout=3) as r:
                    if json.loads(r.read()).get("status") == "UP":
                        print(f"   {name} is up")
                        del pending[name]
            except Exception:
                pass
        if pending:
            time.sleep(2)
    if pending:
        sys.exit(f"services not healthy after {timeout}s: {', '.join(pending)} "
                 "(check `docker compose ps` / `docker compose logs <service>`)")


def main():
    step("waiting for services")
    wait_for_stack()

    step("market data")
    _, price = call("GET", f"{MARKET}/api/market/price/{SYMBOL}")
    print(f"   {SYMBOL} mock price: {price and price.get('price')}")

    step("instrument + traders")
    instrument_id = ensure_instrument()
    buyer = ensure_portfolio(BUYER)
    seller = ensure_portfolio(SELLER)
    call("POST", f"{PORTFOLIO}/api/portfolio/{BUYER}/deposit", {"amount": PRICE * QTY * 2})
    # give the seller shares to sell (seeds an opening position)
    call("POST", f"{PORTFOLIO}/api/portfolio/{SELLER}/update-position", {
        "instrumentId": instrument_id, "symbol": SYMBOL, "quantity": QTY, "price": PRICE - 10})
    print(f"   instrument {instrument_id}")

    step(f"seller posts LIMIT SELL {QTY} @ {PRICE}")
    sell = place(SELLER, seller["id"], instrument_id, "SELL", PRICE, QTY)
    print(f"   {sell['id']} -> {sell['status']}")

    step(f"buyer sends crossing LIMIT BUY {QTY} @ {PRICE + 1}")
    buy = place(BUYER, buyer["id"], instrument_id, "BUY", PRICE + 1, QTY)
    print(f"   {buy['id']} -> {buy['status']}")

    step("waiting for execution reports")
    sell = wait_for_final(sell["id"])
    buy = wait_for_final(buy["id"])
    for name, o in (("SELL", sell), ("BUY", buy)):
        print(f"   {name}: status={o['status']} executedPrice={o.get('executedPrice')} "
              f"reason={o.get('failureReason')}")

    step("portfolios after trade")
    for name, uid in (("buyer", BUYER), ("seller", SELLER)):
        _, p = call("GET", f"{PORTFOLIO}/api/portfolio/{uid}")
        pos = [(x["symbol"], x["quantity"]) for x in p.get("positions", [])]
        print(f"   {name}: cash={p['cashBalance']} positions={pos}")

    passed = sell["status"] == "FILLED" and buy["status"] == "FILLED"
    print("\nRESULT:", "PASS" if passed else "FAIL")
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
