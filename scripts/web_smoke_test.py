#!/usr/bin/env python3
"""
End-to-end check of the web gateway (http://localhost:3000) against the running stack:
register -> session cookie -> market data -> place/cancel orders -> portfolio -> leaderboard.

Each run registers a brand-new random account, so it needs no saved credentials.
Standard library only:  python scripts/web_smoke_test.py
"""
import http.cookiejar
import json
import secrets
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:3000"
FAILURES = []

jar = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


def call(method, path, body=None, use_session=True):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json"} if data else {})
    open_ = opener.open if use_session else urllib.request.urlopen
    try:
        with open_(req, timeout=15) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw) if raw else None
        except ValueError:
            return e.code, None
    except urllib.error.URLError as e:
        sys.exit(f"cannot reach {BASE}: {e.reason} (is the web container running?)")


def check(cond, msg):
    print(f"   [{'ok' if cond else 'FAIL'}] {msg}")
    if not cond:
        FAILURES.append(msg)


def wait_order(order_id, done=("FILLED", "CANCELLED", "FAILED"), timeout=15):
    deadline = time.time() + timeout
    while time.time() < deadline:
        _, orders = call("GET", "/api/orders")
        o = next((x for x in orders or [] if x["id"] == order_id), None)
        if o and o["status"] in done:
            return o
        time.sleep(0.5)
    return o


def main():
    username = "smoke_" + secrets.token_hex(4)
    password = secrets.token_urlsafe(12)

    print("== auth")
    status, _ = call("GET", "/api/portfolio")
    check(status == 401, "account endpoints need a session (401 when signed out)")
    status, me = call("POST", "/api/auth/register", {"username": username, "password": password})
    check(status == 201 and me["username"] == username, f"registered {username}")
    status, _ = call("POST", "/api/auth/register", {"username": username.upper(), "password": password})
    check(status == 409, "duplicate username (any case) refused")
    status, _ = call("POST", "/api/auth/login", {"username": username, "password": "wrong-password"}, use_session=False)
    check(status == 401, "wrong password refused")
    status, me2 = call("GET", "/api/auth/me")
    check(status == 200 and me2["userId"] == me["userId"], "session cookie identifies the user")

    print("\n== market data")
    _, markets = call("GET", "/api/markets")
    check(markets and "AAPL" in markets, f"markets: {markets}")
    _, quote = call("GET", "/api/market/AAPL")
    check(quote and quote["price"] > 0, f"AAPL quote {quote and quote['price']}")
    _, book = call("GET", "/api/market/AAPL/book")
    depth = book["depth"]
    check(depth["bids"] and depth["asks"], f"live book: bid {depth['bids'][0]['price'] if depth['bids'] else None} / ask {depth['asks'][0]['price'] if depth['asks'] else None}")
    check(len(book["trades"]) > 0, f"recent trades: {len(book['trades'])}")
    _, candles = call("GET", "/api/market/AAPL/candles?interval=5s")
    check(len(candles["candles"]) > 0, f"5s candles: {len(candles['candles'])}")

    print("\n== starting account")
    _, p = call("GET", "/api/portfolio")
    check(p["cashBalance"] == 100000 and p["totalPnl"] == 0, f"GBP 100,000 starting cash, P&L {p['totalPnl']}")

    print("\n== trading")
    status, bad = call("POST", "/api/orders", {"symbol": "AAPL", "side": "BUY", "type": "LIMIT", "quantity": 5})
    check(status == 400, f"limit order without price refused: {bad and bad.get('message')}")
    status, bad = call("POST", "/api/orders", {"symbol": "AAPL", "side": "SELL", "type": "MARKET", "quantity": 5})
    check(status == 400, f"selling shares you don't own refused: {bad and bad.get('message')}")

    status, buy = call("POST", "/api/orders", {"symbol": "AAPL", "side": "BUY", "type": "MARKET", "quantity": 20})
    check(status == 201, "market buy accepted")
    buy = wait_order(buy["id"])
    check(buy["status"] == "FILLED", f"market buy filled: 20 @ {buy['executedPrice']}")

    # a limit far below the market rests, then gets cancelled
    status, limit = call("POST", "/api/orders", {"symbol": "AAPL", "side": "BUY", "type": "LIMIT", "quantity": 5, "price": 50})
    check(status == 201, "resting limit buy accepted")
    _, p = call("GET", "/api/portfolio")
    check(p["reservedCash"] == 250, f"GBP 250 reserved for it (got {p['reservedCash']})")
    status, _ = call("DELETE", f"/api/orders/{limit['id']}")
    check(status == 200, "cancel accepted")
    limit = wait_order(limit["id"], done=("CANCELLED",))
    check(limit["status"] == "CANCELLED", "exchange confirmed the cancel")

    _, p = call("GET", "/api/portfolio")
    pos = next((x for x in p["positions"] if x["symbol"] == "AAPL"), None)
    check(pos and pos["quantity"] == 20, "portfolio shows 20 AAPL")
    check(p["reservedCash"] == 0, "nothing left reserved")

    status, _ = call("DELETE", "/api/orders/00000000-0000-0000-0000-000000000000")
    check(status in (404, 400), f"can't touch an order that isn't yours/doesn't exist ({status})")

    print("\n== leaderboard + simulator")
    _, rows = call("GET", "/api/leaderboard", use_session=False)
    me_row = next((r for r in rows if r["kind"] == "user" and r["name"] == username), None)
    check(me_row is not None, f"listed on the leaderboard at rank {me_row and me_row['rank']} of {len(rows)}")
    check(any(r["kind"] == "informed" for r in rows), "simulated traders listed too")
    _, sim = call("GET", "/api/simulator/status")
    check(sim and sim["running"], f"simulator running, {sim and sim['agents']} agents")

    print("\n== logout")
    call("POST", "/api/auth/logout")
    status, _ = call("GET", "/api/portfolio")
    check(status == 401, "signed out")

    print("\nRESULT:", "PASS" if not FAILURES else f"FAIL ({len(FAILURES)})")
    for f in FAILURES:
        print("   -", f)
    sys.exit(1 if FAILURES else 0)


if __name__ == "__main__":
    main()
