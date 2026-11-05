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


def eventually(fn, timeout=10, interval=0.3):
    """Polls fn() until it returns something truthy (or time runs out); returns the last value."""
    deadline = time.time() + timeout
    value = fn()
    while not value and time.time() < deadline:
        time.sleep(interval)
        value = fn()
    return value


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

    # right after start-up or a news move one side of the book can be empty or thin, and a MARKET
    # order is then (correctly) rejected or only part-filled — wait until 20 shares are on offer
    offered = eventually(lambda: sum(l["quantity"] for l in call("GET", "/api/market/AAPL/book")[1]["depth"]["asks"]) >= 20,
                         timeout=120, interval=1)
    check(offered, "at least 20 AAPL on offer in the book")
    status, buy = call("POST", "/api/orders", {"symbol": "AAPL", "side": "BUY", "type": "MARKET", "quantity": 20})
    check(status == 201, "market buy accepted")
    buy = wait_order(buy["id"])
    check(buy["status"] == "FILLED", f"market buy filled: 20 @ {buy['executedPrice']}")
    check(abs(buy["feesPaid"] - round(buy["totalValue"] * 0.001, 4)) < 0.01,
          f"market buy paid the 0.10% taker fee ({buy['feesPaid']} on {buy['totalValue']})")

    # a limit 5% below the market (inside the 10% price band) rests, then gets cancelled
    bid = call("GET", "/api/market/AAPL/book")[1]["depth"]["bids"][0]["price"]
    price = round(bid * 0.95, 2)
    status, limit = call("POST", "/api/orders", {"symbol": "AAPL", "side": "BUY", "type": "LIMIT", "quantity": 5, "price": price})
    check(status == 201, "resting limit buy accepted")
    _, p = call("GET", "/api/portfolio")
    reserved = round(price * 5 * 1.001, 4)
    check(abs(p["reservedCash"] - reserved) < 0.001, f"{reserved} reserved for it, incl. the worst-case fee (got {p['reservedCash']})")
    check(p["feesPaid"] > 0, f"portfolio shows the fees paid so far ({p['feesPaid']})")
    status, _ = call("DELETE", f"/api/orders/{limit['id']}")
    check(status == 200, "cancel accepted")
    limit = wait_order(limit["id"], done=("CANCELLED",))
    check(limit["status"] == "CANCELLED", "exchange confirmed the cancel")

    # the reservation is returned by a separate call right after the order is marked cancelled
    p = eventually(lambda: (lambda x: x if x["reservedCash"] == 0 else None)(call("GET", "/api/portfolio")[1])) \
        or call("GET", "/api/portfolio")[1]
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

    print("\n== backtests")
    _, strategies = call("GET", "/api/backtests/strategies", use_session=False)
    check([s["key"] for s in strategies] == ["buyhold", "sma", "meanrev"], "built-in strategies listed")
    status, bad = call("POST", "/api/backtests/run", {"strategy": "sma", "symbol": "AAPL", "durationSeconds": 900,
                                                      "params": {"fast": 50, "slow": 10}})
    check(status == 400, f"bad parameters refused: {bad and bad.get('message')}")
    t0 = time.time()
    status, run = call("POST", "/api/backtests/run", {"strategy": "meanrev", "symbol": "MSFT", "durationSeconds": 900,
                                                      "seed": 7, "params": {}})
    check(status == 201 and run["metrics"]["ticks"] == 3600,
          f"15-minute backtest ran in {time.time() - t0:.1f}s: {run.get('name')} {run['metrics']['totalReturnPct']:+.2f}%")
    check(len(run["metrics"]["equityCurve"]) > 10, "result includes an equity curve")
    status, again = call("POST", "/api/backtests/run", {"strategy": "meanrev", "symbol": "MSFT", "durationSeconds": 900,
                                                        "seed": 7, "params": {}})
    check(again["metrics"]["finalEquity"] == run["metrics"]["finalEquity"], "same seed + settings = same result")

    upload = {"name": "MyPythonStrategy", "seed": 7, "metrics": dict(run["metrics"]), "logs": ["hello"]}
    status, saved = call("POST", "/api/backtests/results", upload)
    check(status == 201 and saved["source"] == "sdk", "SDK-style upload saved")
    status, _ = call("POST", "/api/backtests/results", {"name": "x", "metrics": {"finalEquity": "lots"}})
    check(status == 400, "malformed upload refused")
    _, mine = call("GET", "/api/backtests")
    check(len(mine) == 3 and "equityCurve" not in mine[0]["metrics"], f"list shows my {len(mine)} runs, without curves")

    # a second user can't see or delete the first user's runs
    other = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def as_other(method, path, body=None):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(BASE + path, data=data, method=method,
                                     headers={"Content-Type": "application/json"} if data else {})
        try:
            with other.open(req, timeout=15) as r:
                raw = r.read()
                return r.status, json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            return e.code, None
    as_other("POST", "/api/auth/register", {"username": "smoke_" + secrets.token_hex(4), "password": secrets.token_urlsafe(12)})
    status, theirs = as_other("GET", "/api/backtests")
    check(status == 200 and theirs == [], "another user sees none of my backtests")
    status, _ = as_other("GET", f"/api/backtests/{run['id']}")
    check(status == 404, "another user can't open my backtest")
    status, _ = as_other("DELETE", f"/api/backtests/{run['id']}")
    check(status == 404, "another user can't delete my backtest")

    status, _ = call("DELETE", f"/api/backtests/{run['id']}")
    check(status == 204, "I can delete my own")
    _, mine = call("GET", "/api/backtests")
    check(len(mine) == 2, "deleted run is gone")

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
