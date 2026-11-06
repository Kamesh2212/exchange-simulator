#!/usr/bin/env python3
"""
End-to-end smoke test for the local exchange stack (docker compose up).

Every run uses a brand-new symbol and brand-new traders, so orders left resting in the
book by earlier runs can never interfere. Scenarios:

  1. crossing orders fill; cash, shares, reservations and realized P&L settle correctly
  2. partial fill, then cancel: the filled part settles, the rest is released
  3. a buyer cannot commit the same cash to two orders (reservation / no double-spend)
  4. a seller cannot sell shares they don't have
  5. cancelling a finished order is refused
  6. a MARKET order larger than the book: remainder cancelled, reservation released
  7. (if market-simulator is up) a user buys and sells AAPL against the simulated market

Standard library only:  python scripts/smoke_test.py
"""
import json
import random
import string
import sys
import time
import urllib.error
import urllib.request
import uuid

INSTRUMENT = "http://localhost:8081"
ORDERS = "http://localhost:8084"
PORTFOLIO = "http://localhost:8085"
MARKET = "http://localhost:8087"

FAILURES = []


# ---------------------------------------------------------------- http helpers

def call(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw) if raw else None
        except ValueError:
            return e.code, {"raw": raw.decode(errors="replace")}
    except urllib.error.URLError as e:
        sys.exit(f"cannot reach {url}: {e.reason}  (is `docker compose up` running?)")


def with_retry(fn, what):
    # order-service resolves other services via Eureka; right after startup its cache
    # can be empty for ~30s, which shows up as 5xx. Retry those only.
    for _ in range(12):
        status, body = fn()
        if status < 500:
            return status, body
        print(f"   {what}: service not ready yet ({status}), retrying in 5s...")
        time.sleep(5)
    sys.exit(f"{what} kept failing; check `docker compose logs order-service`")


def check(cond, msg):
    print(f"   [{'ok' if cond else 'FAIL'}] {msg}")
    if not cond:
        FAILURES.append(msg)


def num(v):
    return round(float(v or 0), 4)


def eventually(fn, timeout=10, interval=0.3):
    """Polls fn() until it returns a truthy value (or the timeout passes) and returns the last value.

    Some effects follow an order's final status by a moment: e.g. the reservation is returned by a
    separate call to portfolio-service right after the order is marked cancelled.
    """
    deadline = time.time() + timeout
    value = fn()
    while not value and time.time() < deadline:
        time.sleep(interval)
        value = fn()
    return value


# ---------------------------------------------------------------- domain helpers

def wait_for_stack(timeout=180):
    services = {"instrument": INSTRUMENT, "exchange": "http://localhost:8083",
                "orders": ORDERS, "portfolio": PORTFOLIO, "market-data": MARKET}
    pending = dict(services)
    deadline = time.time() + timeout
    while pending and time.time() < deadline:
        for name, base in list(pending.items()):
            try:
                with urllib.request.urlopen(f"{base}/actuator/health", timeout=3) as r:
                    if json.loads(r.read()).get("status") == "UP":
                        del pending[name]
            except Exception:
                pass
        if pending:
            time.sleep(2)
    if pending:
        sys.exit(f"services not healthy after {timeout}s: {', '.join(pending)}")
    print("   all services up")


def new_instrument():
    symbol = "T" + "".join(random.choices(string.ascii_uppercase, k=5))
    status, body = call("POST", f"{INSTRUMENT}/api/instruments", {
        "symbol": symbol, "name": f"Smoke test {symbol}", "instrumentType": "STOCK",
        "exchange": "LSE", "currency": "GBP"})
    assert status in (200, 201), f"create instrument failed: {status} {body}"
    return symbol, body["id"]


class Trader:
    def __init__(self, name, cash=0, shares=0, symbol=None, instrument_id=None, cost=0):
        self.name = name
        self.user_id = str(uuid.uuid4())
        status, body = call("POST", f"{PORTFOLIO}/api/portfolio", {"userId": self.user_id})
        assert status in (200, 201), f"create portfolio failed: {status} {body}"
        self.portfolio_id = body["id"]
        if cash:
            call("POST", f"{PORTFOLIO}/api/portfolio/{self.user_id}/deposit", {"amount": cash})
        if shares:
            call("POST", f"{PORTFOLIO}/api/portfolio/{self.user_id}/update-position", {
                "instrumentId": instrument_id, "symbol": symbol, "quantity": shares, "price": cost})

    def portfolio(self):
        return call("GET", f"{PORTFOLIO}/api/portfolio/{self.user_id}")[1]

    def position(self, symbol):
        for p in self.portfolio().get("positions", []):
            if p["symbol"] == symbol:
                return p
        return None

    def order(self, symbol, instrument_id, side, price, qty, order_type="LIMIT", stop=None, tif=None):
        body = {"userId": self.user_id, "portfolioId": self.portfolio_id,
                "instrumentId": instrument_id, "symbol": symbol,
                "orderType": order_type, "side": side, "quantity": qty}
        if price is not None:
            body["price"] = price
        if stop is not None:
            body["stopPrice"] = stop
        if tif is not None:
            body["timeInForce"] = tif
        return with_retry(lambda: call("POST", f"{ORDERS}/api/orders", body), f"{self.name} {side}")


def get_order(order_id):
    return call("GET", f"{ORDERS}/api/orders/{order_id}")[1]


def wait_status(order_id, wanted, timeout=10):
    deadline = time.time() + timeout
    o = None
    while time.time() < deadline:
        o = get_order(order_id)
        if o and o["status"] in wanted:
            return o
        time.sleep(0.3)
    return o


def cancel(order_id):
    return call("DELETE", f"{ORDERS}/api/orders/{order_id}")


# ---------------------------------------------------------------- scenarios

def scenario_opening_auction(symbol, iid):
    print("\n== 0. a new instrument opens with an auction: crossing orders wait, then trade at one price")
    seller = Trader("auction-seller", shares=11, symbol=symbol, instrument_id=iid, cost=150)
    buyer = Trader("auction-buyer", cash=5000)
    _, sell = seller.order(symbol, iid, "SELL", 190, 10)
    _, buy = buyer.order(symbol, iid, "BUY", 191, 10)
    time.sleep(1)
    check(get_order(buy["id"])["status"] == "EXECUTING",
          "crossing orders rest during the opening auction instead of trading at once")
    # (a MARKET sell: a MARKET buy can't be priced for its cash reservation before the first trade)
    _, mkt = seller.order(symbol, iid, "SELL", None, 1, order_type="MARKET")
    mkt = wait_status(mkt["id"], {"FAILED", "FILLED", "CANCELLED"}, timeout=20)
    check(mkt["status"] == "FAILED" and "opening auction" in (mkt.get("failureReason") or ""),
          f"MARKET orders are refused during the auction: {mkt.get('failureReason')}")

    # the auction lasts OPENING_AUCTION_SECONDS (30 by default)
    sell = wait_status(sell["id"], {"FILLED"}, timeout=90)
    buy = wait_status(buy["id"], {"FILLED"}, timeout=10)
    check(sell["status"] == "FILLED" and buy["status"] == "FILLED", "both filled when the auction ended")
    check(num(sell["executedPrice"]) == num(buy["executedPrice"]) == 190,
          f"one price for both: the most volume, then the lower price (sell {sell['executedPrice']}, buy {buy['executedPrice']})")
    check(num(buy["feesPaid"]) == 0.38 and num(sell["feesPaid"]) == 0.38,
          f"auction trades pay the 0.02% maker fee on both sides ({buy['feesPaid']}, {sell['feesPaid']})")


def scenario_cross(symbol, iid):
    print("\n== 1. crossing orders fill and settle")
    seller = Trader("seller", shares=10, symbol=symbol, instrument_id=iid, cost=150)
    buyer = Trader("buyer", cash=5000)

    _, sell = seller.order(symbol, iid, "SELL", 190, 10)
    check(seller.position(symbol)["reservedQuantity"] == 10, "seller's 10 shares reserved while order rests")

    _, buy = buyer.order(symbol, iid, "BUY", 191, 10)
    sell = wait_status(sell["id"], {"FILLED", "FAILED", "CANCELLED"})
    buy = wait_status(buy["id"], {"FILLED", "FAILED", "CANCELLED"})
    check(sell["status"] == "FILLED", f"sell FILLED (got {sell['status']})")
    check(buy["status"] == "FILLED", f"buy FILLED (got {buy['status']})")
    check(num(buy["executedPrice"]) == 190, "executed at the resting price 190")

    # fees: the buyer took liquidity (taker 0.10% of 1900 = 1.90), the seller provided it (maker 0.02% = 0.38)
    check(num(buy["feesPaid"]) == 1.9, f"buy order paid the 0.10% taker fee 1.90 (got {buy['feesPaid']})")
    check(num(sell["feesPaid"]) == 0.38, f"sell order paid the 0.02% maker fee 0.38 (got {sell['feesPaid']})")

    b, s = buyer.portfolio(), seller.portfolio()
    check(num(b["cashBalance"]) == 3098.1, f"buyer paid 1900 + 1.90 fee (cash {b['cashBalance']})")
    check(num(b["feesPaid"]) == 1.9, f"buyer's portfolio shows 1.90 fees paid (got {b['feesPaid']})")
    b = eventually(lambda: (lambda p: p if num(p["reservedCash"]) == 0 else None)(buyer.portfolio())) or buyer.portfolio()
    check(num(b["reservedCash"]) == 0, f"buyer's reservation fully released (reserved {b['reservedCash']})")
    check(buyer.position(symbol)["quantity"] == 10, "buyer holds 10 shares")
    check(num(s["cashBalance"]) == 1899.62, f"seller received 1900 - 0.38 fee (cash {s['cashBalance']})")
    check(num(s["realizedPnl"]) == 399.62, f"seller realized (190-150)*10 - 0.38 fee = 399.62 (got {s['realizedPnl']})")
    check(seller.position(symbol) is None, "seller's position closed")


def scenario_partial_then_cancel(symbol, iid):
    print("\n== 2. partial fill, then cancel")
    seller = Trader("seller2", shares=10, symbol=symbol, instrument_id=iid, cost=100)
    buyer = Trader("buyer2", cash=5000)

    _, sell = seller.order(symbol, iid, "SELL", 192, 10)   # +1%: well inside the circuit breaker
    _, buy = buyer.order(symbol, iid, "BUY", 192, 4)
    wait_status(buy["id"], {"FILLED"})
    sell = wait_status(sell["id"], {"PARTIALLY_FILLED"})
    check(sell["status"] == "PARTIALLY_FILLED", f"sell PARTIALLY_FILLED (got {sell['status']})")
    check(num(sell["filledQuantity"]) == 4, "4 of 10 filled")
    check(num(seller.portfolio()["cashBalance"]) == 767.8464, "partial fill already settled: seller got 768 - 0.1536 maker fee")

    status, body = cancel(sell["id"])
    check(status == 200 and body["status"] == "PENDING_CANCEL", f"cancel accepted -> PENDING_CANCEL ({status})")
    sell = wait_status(sell["id"], {"CANCELLED"})
    check(sell["status"] == "CANCELLED", f"exchange confirmed cancel (got {sell['status']})")

    pos = eventually(lambda: (lambda p: p if p and p["reservedQuantity"] == 0 else None)(seller.position(symbol)))         or seller.position(symbol)
    check(pos is not None and pos["quantity"] == 6 and pos["reservedQuantity"] == 0,
          f"seller keeps 6 shares, none reserved ({pos and (pos['quantity'], pos['reservedQuantity'])})")


def scenario_no_double_spend(symbol, iid):
    print("\n== 3. cash can't be committed twice")
    buyer = Trader("buyer3", cash=1500)

    # 5 @ 185 = 925, plus the worst-case 0.10% fee = 925.925 reserved; rests (nobody sells that low)
    status1, o1 = buyer.order(symbol, iid, "BUY", 185, 5)
    status2, o2 = buyer.order(symbol, iid, "BUY", 185, 5)     # would need another 925.925
    check(status1 == 201, "first order accepted")
    check(status2 == 400, f"second order refused: {o2.get('message') if o2 else status2}")
    p = buyer.portfolio()
    check(num(p["reservedCash"]) == 925.925 and num(p["availableCash"]) == 574.075,
          f"925.925 reserved (incl. fee), 574.075 available ({p['reservedCash']}, {p['availableCash']})")
    check(get_order(o1["id"])["status"] == "EXECUTING", "the order is resting in the book")

    cancel(o1["id"])
    wait_status(o1["id"], {"CANCELLED"})
    released = eventually(lambda: num(buyer.portfolio()["reservedCash"]) == 0)
    check(released, "cancel released the reservation")


def scenario_no_naked_sell(symbol, iid):
    print("\n== 4. can't sell shares you don't have")
    trader = Trader("nosharer", cash=1000)
    status, body = trader.order(symbol, iid, "SELL", 100, 5)
    check(status == 400, f"refused with 400: {body.get('message') if body else status}")


def scenario_cancel_finished(symbol, iid):
    print("\n== 5. cancelling a finished order is refused")
    seller = Trader("seller5", shares=1, symbol=symbol, instrument_id=iid, cost=100)
    buyer = Trader("buyer5", cash=1000)
    seller.order(symbol, iid, "SELL", 193, 1)
    _, buy = buyer.order(symbol, iid, "BUY", 193, 1)
    wait_status(buy["id"], {"FILLED"})
    status, body = cancel(buy["id"])
    check(status == 422, f"refused with 422: {body.get('message') if body else status}")


def scenario_market_remainder(symbol, iid):
    print("\n== 6. MARKET order larger than the book: remainder cancelled, reservation released")
    seller = Trader("seller6", shares=3, symbol=symbol, instrument_id=iid, cost=100)
    buyer = Trader("buyer6", cash=2000)
    seller.order(symbol, iid, "SELL", 195, 3)    # last trade 193: within 5% MARKET protection (202.65)

    status, buy = buyer.order(symbol, iid, "BUY", None, 5, order_type="MARKET")
    check(status == 201, f"market order accepted ({status})")
    buy = wait_status(buy["id"], {"CANCELLED", "FILLED", "FAILED"})
    check(buy["status"] == "CANCELLED", f"remainder cancelled by exchange (got {buy['status']})")
    check(num(buy["filledQuantity"]) == 3, f"3 of 5 filled (got {buy['filledQuantity']})")

    p = eventually(lambda: (lambda x: x if num(x["reservedCash"]) == 0 else None)(buyer.portfolio())) or buyer.portfolio()
    check(num(p["cashBalance"]) == 1414.415, f"paid 3 x 195 = 585 + 0.585 taker fee (cash {p['cashBalance']})")
    check(num(p["reservedCash"]) == 0, f"nothing left reserved (reserved {p['reservedCash']})")


def scenario_market_rules(symbol, iid):
    print("\n== 8. market rules: tick size, price band, lot size, MARKET protection (last trade 195)")
    buyer = Trader("rules-buyer", cash=5000)

    def rejected(order, why):
        # every order starts EXECUTING; wait for the exchange's answer (a final status)
        o = wait_status(order["id"], {"FAILED", "FILLED", "CANCELLED"}, timeout=20)
        reason = o.get("failureReason") or ""
        check(o["status"] == "FAILED" and why in reason, f"{why!r}: {o['status']} - {reason}")

    _, o = buyer.order(symbol, iid, "BUY", 194.995, 1)
    rejected(o, "tick size")
    _, o = buyer.order(symbol, iid, "BUY", 150, 1)              # 23% below the last trade
    rejected(o, "more than 10%")
    _, o = buyer.order(symbol, iid, "BUY", 194, 1.5)
    rejected(o, "lot size")

    # only offer 5.6% above the last trade: a MARKET buy may go at most 5% (204.75), so it can't fill
    seller = Trader("rules-seller", shares=2, symbol=symbol, instrument_id=iid, cost=100)
    _, ask = seller.order(symbol, iid, "SELL", 206, 2)
    _, o = buyer.order(symbol, iid, "BUY", None, 1, order_type="MARKET")
    rejected(o, "MARKET protection")
    cancel(ask["id"])

    p = eventually(lambda: (lambda x: x if num(x["reservedCash"]) == 0 else None)(buyer.portfolio())) or buyer.portfolio()
    check(num(p["reservedCash"]) == 0 and num(p["cashBalance"]) == 5000,
          f"rejected orders cost nothing and reserve nothing (cash {p['cashBalance']}, reserved {p['reservedCash']})")


def scenario_circuit_breaker(symbol, iid):
    print("\n== 9. circuit breaker: a 5% move halts the instrument; it reopens with an auction (last trade 195)")
    seller = Trader("breaker-seller", shares=10, symbol=symbol, instrument_id=iid, cost=100)
    buyer = Trader("breaker-buyer", cash=10000)

    seller.order(symbol, iid, "SELL", 205, 1)
    _, jump = buyer.order(symbol, iid, "BUY", 205, 1)        # 195 -> 205 = +5.1% within a minute
    jump = wait_status(jump["id"], {"FILLED"})
    check(jump["status"] == "FILLED", "the trade that moved the price stands")

    _, bid = buyer.order(symbol, iid, "BUY", 206, 2)
    _, ask = seller.order(symbol, iid, "SELL", 204, 2)        # crosses the bid — but trading is halted
    _, mkt = seller.order(symbol, iid, "SELL", None, 1, order_type="MARKET")
    mkt = wait_status(mkt["id"], {"FAILED", "FILLED", "CANCELLED"}, timeout=20)
    reason = mkt.get("failureReason") or ""
    check(mkt["status"] == "FAILED" and "halted" in reason and "price moved" in reason,
          f"MARKET orders are refused while halted: {reason}")
    check(get_order(bid["id"])["status"] == "EXECUTING" and get_order(ask["id"])["status"] == "EXECUTING",
          "crossing limit orders rest while halted")

    # the halt lasts HALT_SECONDS (120 by default), then the reopening auction trades them together
    bid = wait_status(bid["id"], {"FILLED"}, timeout=180)
    ask = wait_status(ask["id"], {"FILLED"}, timeout=10)
    check(bid["status"] == "FILLED" and ask["status"] == "FILLED", "reopening auction filled both")
    check(num(bid["executedPrice"]) == num(ask["executedPrice"]) == 204,
          f"at one price: equal volume either way, both 1 from the last trade 205, so the lower (got {bid['executedPrice']})")


def scenario_order_types(symbol, iid):
    print("\n== 10. order types: IOC, FOK and a stop-loss (last trade 204)")
    seller = Trader("types-seller", shares=10, symbol=symbol, instrument_id=iid, cost=100)
    buyer = Trader("types-buyer", cash=20000)

    # IOC: 3 offered, 5 wanted -> 3 fill, the other 2 are cancelled straight away
    seller.order(symbol, iid, "SELL", 204, 3)
    _, ioc = buyer.order(symbol, iid, "BUY", 204, 5, tif="IOC")
    ioc = wait_status(ioc["id"], {"CANCELLED", "FILLED", "FAILED"})
    check(ioc["status"] == "CANCELLED" and num(ioc["filledQuantity"]) == 3 and ioc["timeInForce"] == "IOC",
          f"IOC filled what it could (3 of 5) and cancelled the rest ({ioc['status']}, {ioc['filledQuantity']})")

    # FOK: only 2 offered, 5 wanted -> nothing trades
    seller.order(symbol, iid, "SELL", 204.5, 2)
    _, fok = buyer.order(symbol, iid, "BUY", 205, 5, tif="FOK")
    fok = wait_status(fok["id"], {"CANCELLED", "FILLED", "FAILED"})
    check(fok["status"] == "FAILED" and num(fok["filledQuantity"]) == 0 and "FOK" in (fok.get("failureReason") or ""),
          f"FOK that can't fill completely trades nothing: {fok.get('failureReason')}")

    # stop-loss: a holder's SELL STOP at 202 waits hidden, then sells at market when 202 trades
    holder = Trader("stop-holder", shares=5, symbol=symbol, instrument_id=iid, cost=150)
    _, stop = holder.order(symbol, iid, "SELL", None, 5, order_type="STOP", stop=202)
    time.sleep(1)
    check(get_order(stop["id"])["status"] == "EXECUTING", "stop-loss is waiting for its trigger")
    check(holder.position(symbol)["reservedQuantity"] == 5, "its shares are reserved meanwhile")

    buyer.order(symbol, iid, "BUY", 201, 10)                 # where the stop will sell
    seller.order(symbol, iid, "SELL", 202, 1)
    buyer.order(symbol, iid, "BUY", 202, 1)                  # a trade at 202 sets it off
    stop = wait_status(stop["id"], {"FILLED", "CANCELLED", "FAILED"})
    check(stop["status"] == "FILLED" and num(stop["executedPrice"]) == 201,
          f"stop fired as a MARKET sell into the 201 bid ({stop['status']} @ {stop['executedPrice']})")
    check(holder.position(symbol) is None, "the stop-loss closed the position")


SIMULATOR = "http://localhost:8090"


def simulator_running():
    try:
        with urllib.request.urlopen(f"{SIMULATOR}/api/simulator/status", timeout=3) as r:
            s = json.loads(r.read())
            return s.get("running") and s.get("connected")
    except Exception:
        return False


def two_sided(symbol, timeout=120):
    """Waits until the simulated market has both a bid and an ask in `symbol`.

    Right after start-up (or a big news move) market makers can hit their position limits and
    one side of the book briefly empties; a MARKET order then is — correctly — rejected.
    """
    def quote():
        with urllib.request.urlopen(f"{SIMULATOR}/api/simulator/status", timeout=5) as r:
            inst = next(i for i in json.loads(r.read())["instruments"] if i["symbol"] == symbol)
        return inst if inst["bestBid"] and inst["bestAsk"] else None
    return eventually(quote, timeout=timeout, interval=1)


def scenario_trade_live_market():
    print("\n== 7. a user trades against the simulated market (AAPL)")
    status, inst = call("GET", f"{INSTRUMENT}/api/instruments/symbol/AAPL")
    check(status == 200, "AAPL is listed (by the simulator)")
    iid = inst["id"]
    trader = Trader("live-trader", cash=10000)

    q = two_sided("AAPL")
    check(q is not None, f"AAPL has buyers and sellers (bid {q and q['bestBid']} / ask {q and q['bestAsk']})")
    _, buy = trader.order("AAPL", iid, "BUY", None, 10, order_type="MARKET")
    buy = wait_status(buy["id"], {"FILLED", "CANCELLED", "FAILED"})
    check(buy["status"] == "FILLED", f"MARKET buy filled by simulated liquidity (got {buy['status']})")
    px = num(buy["executedPrice"])
    check(px > 0, f"bought 10 AAPL @ {px}")

    two_sided("AAPL")
    _, sell = trader.order("AAPL", iid, "SELL", None, 10, order_type="MARKET")
    sell = wait_status(sell["id"], {"FILLED", "CANCELLED", "FAILED"})
    check(sell["status"] == "FILLED", f"MARKET sell filled (got {sell['status']})")

    p = eventually(lambda: (lambda x: x if num(x["reservedCash"]) == 0 else None)(trader.portfolio())) or trader.portfolio()
    check(trader.position("AAPL") is None, "round trip leaves no position")
    check(num(p["reservedCash"]) == 0, "no cash left reserved")
    expected_fees = round((num(buy["totalValue"]) + num(sell["totalValue"])) * 0.001, 4)
    check(abs(num(p["feesPaid"]) - expected_fees) < 0.01,
          f"both MARKET orders paid the 0.10% taker fee: {p['feesPaid']} (expected ~{expected_fees})")
    print(f"   round-trip realized P&L: {p['realizedPnl']} (spread + fees: buy {px}, sell {sell['executedPrice']}, fees {p['feesPaid']})")


def main():
    print("== waiting for services")
    wait_for_stack()
    symbol, iid = new_instrument()
    print(f"   using fresh instrument {symbol}")

    scenario_opening_auction(symbol, iid)
    scenario_cross(symbol, iid)
    scenario_partial_then_cancel(symbol, iid)
    scenario_no_double_spend(symbol, iid)
    scenario_no_naked_sell(symbol, iid)
    scenario_cancel_finished(symbol, iid)   # leaves a trade at 193, which MARKET pricing uses
    scenario_market_remainder(symbol, iid)
    scenario_market_rules(symbol, iid)      # last trade is now 195
    scenario_circuit_breaker(symbol, iid)
    scenario_order_types(symbol, iid)       # after the reopening auction at 204
    if simulator_running():
        scenario_trade_live_market()
    else:
        print("\n== 7. skipped: market-simulator not running")

    print("\nRESULT:", "PASS" if not FAILURES else f"FAIL ({len(FAILURES)} checks failed)")
    for f in FAILURES:
        print("   -", f)
    sys.exit(0 if not FAILURES else 1)


if __name__ == "__main__":
    main()
