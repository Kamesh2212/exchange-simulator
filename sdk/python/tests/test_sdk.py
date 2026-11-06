"""SDK tests against a fake server (no network). Run: python -m unittest discover -s tests"""
import io
import os
import sys
import unittest
from contextlib import redirect_stdout

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from exchange_sim import Strategy, run_backtest, run_live  # noqa: E402
from exchange_sim._http import ApiError  # noqa: E402
from exchange_sim.report import format_report, sparkline  # noqa: E402
from exchange_sim.strategy import Context, Market  # noqa: E402


def observation(tick, done=False, fills=(), placed=(), rejected=(), positions=None, open_orders=()):
    return {
        "id": "bt1", "tick": tick, "ticksRemaining": 0, "done": done, "timeSeconds": tick * 0.25,
        "markets": {"AAPL": {"bid": 99.9 + tick / 100, "ask": 100.1 + tick / 100, "last": 100.0,
                             "mid": 100.0, "bids": [[99.9, 10]], "asks": [[100.1, 10]]}},
        "fills": list(fills), "closed": [], "openOrders": list(open_orders),
        "account": {"cash": 100000, "reservedCash": 0, "availableCash": 100000, "equity": 100000,
                    "realizedPnl": 0, "positions": positions or {}},
        "placed": list(placed), "rejected": list(rejected),
    }


METRICS = {"startingCash": 100000, "finalEquity": 100500, "totalPnl": 500, "totalReturnPct": 0.5,
           "maxDrawdownPct": 1.2, "sharpe": 1.8, "annualVolatilityPct": 12.0, "realizedPnl": 400,
           "unrealizedPnl": 100, "fills": 3, "winningSells": 1, "losingSells": 0, "winRatePct": 100.0,
           "buyAndHoldReturnPct": {"AAPL": 0.3}, "ticks": 12, "simulatedMinutes": 0.05,
           "equityCurve": [{"tick": 0, "equity": 100000}, {"tick": 12, "equity": 100500}]}


class FakeBacktestServer:
    """Plays back a 3-step backtest and records what the client sent."""

    def __init__(self):
        self.requests = []
        self.step_no = 0

    def post(self, path, body=None):
        self.requests.append(("POST", path, body))
        if path == "/api/backtests":
            return {"id": "bt1", "seed": 42, "ticks": 12, "observation": observation(0)}
        self.step_no += 1
        n_cancels = sum(1 for a in body["actions"] if a["op"] == "CANCEL")
        if self.step_no == 1:
            # first order accepted and filled, second rejected
            return observation(4, placed=[{"index": n_cancels, "orderId": "BT-1"}],
                               rejected=[{"index": n_cancels + 1, "reason": "Insufficient available cash"}],
                               fills=[{"orderId": "BT-1", "symbol": "AAPL", "side": "BUY", "quantity": 10,
                                       "price": 100.1, "fee": 1.0, "tick": 0}],
                               positions={"AAPL": {"quantity": 10, "available": 10, "averageCost": 100.1}})
        positions = {"AAPL": {"quantity": 10, "available": 10, "averageCost": 100.1}}
        return observation(4 * self.step_no, done=self.step_no >= 3, positions=positions)

    def get(self, path):
        self.requests.append(("GET", path, None))
        return METRICS

    def delete(self, path):
        self.requests.append(("DELETE", path, None))


class Recorder(Strategy):
    symbols = ["AAPL"]
    every = 4

    def __init__(self):
        self.calls = []
        self.fills = []
        self.orders = []

    def on_start(self, ctx):
        self.calls.append("start")

    def on_tick(self, ctx):
        self.calls.append(f"tick@{ctx.tick}")
        if ctx.tick == 0:
            self.orders.append(ctx.buy("AAPL", 10))
            self.orders.append(ctx.buy("AAPL", 10_000_000, price=100))

    def on_fill(self, ctx, fill):
        self.fills.append((fill.side, fill.quantity, fill.price, ctx.position("AAPL")))

    def on_finish(self, ctx):
        self.calls.append("finish")


class BacktestRunnerTest(unittest.TestCase):

    def run_fake(self, strategy):
        server = FakeBacktestServer()
        with redirect_stdout(io.StringIO()) as out:
            result = run_backtest(strategy, ticks=12, seed=42, http=server)
        return server, result, out.getvalue()

    def test_lifecycle_callbacks_in_order(self):
        s = Recorder()
        _, _, _ = self.run_fake(s)
        self.assertEqual(s.calls, ["start", "tick@0", "tick@4", "tick@8", "finish"])

    def test_orders_are_sent_and_ids_and_rejections_mapped_back(self):
        s = Recorder()
        server, result, _ = self.run_fake(s)
        step1 = [r for r in server.requests if r[1].endswith("/step")][0][2]
        self.assertEqual(step1["advance"], 4)
        self.assertEqual(step1["actions"][0], {"op": "BUY", "symbol": "AAPL", "type": "MARKET", "quantity": 10.0})
        self.assertEqual(step1["actions"][1]["type"], "LIMIT")
        self.assertEqual(s.orders[0].id, "BT-1")
        self.assertIn("Insufficient", s.orders[1].rejected)
        self.assertTrue(any("rejected" in line for line in result.logs))

    def test_cancels_go_before_new_orders(self):
        class CancelAndReplace(Strategy):
            every = 4

            def on_tick(self, ctx):
                if ctx.tick == 0:
                    ctx.cancel("BT-old")
                    ctx.buy("AAPL", 10)
                    ctx.buy("AAPL", 5, price=1)

        server, _, _ = self.run_fake(CancelAndReplace())
        step1 = [r for r in server.requests if r[1].endswith("/step")][0][2]
        self.assertEqual([a["op"] for a in step1["actions"]], ["CANCEL", "BUY", "BUY"])

    def test_fills_reach_the_strategy_with_updated_position(self):
        s = Recorder()
        self.run_fake(s)
        self.assertEqual(s.fills, [("BUY", 10, 100.1, 10)])

    def test_fills_carry_their_fee_and_fees_are_on_by_default(self):
        server, result, _ = self.run_fake(Recorder())
        self.assertEqual(result.fills[0].fee, 1.0)
        create = [r for r in server.requests if r[1] == "/api/backtests"][0][2]
        self.assertIs(create["fees"], True)

    def test_backtest_without_fees_is_requested_explicitly(self):
        server = FakeBacktestServer()
        with redirect_stdout(io.StringIO()):
            run_backtest(Recorder(), ticks=12, seed=42, http=server, fees=False)
        create = [r for r in server.requests if r[1] == "/api/backtests"][0][2]
        self.assertIs(create["fees"], False)

    def test_upload_logs_in_and_posts_the_result(self):
        _, result, _ = self.run_fake(Recorder())

        class FakeWeb:
            def __init__(self):
                self.calls = []

            def post(self, path, body=None):
                self.calls.append((path, body))
                return {"name": body.get("name"), "id": "r1"} if path.endswith("/results") else {}

        web = FakeWeb()
        saved = result.upload("alice", "pw", http=web)
        self.assertEqual(web.calls[0], ("/api/auth/login", {"username": "alice", "password": "pw"}))
        path, body = web.calls[1]
        self.assertEqual(path, "/api/backtests/results")
        self.assertEqual(body["name"], "Recorder")          # defaults to the strategy class name
        self.assertEqual(body["seed"], 42)
        self.assertEqual(body["metrics"]["totalReturnPct"], 0.5)
        self.assertEqual(saved["id"], "r1")

    def test_result_exposes_metrics_and_cleans_up(self):
        server, result, out = self.run_fake(Recorder())
        self.assertEqual(result.seed, 42)
        self.assertEqual(result.total_return_pct, 0.5)
        self.assertEqual(result.sharpe, 1.8)
        self.assertIn(("DELETE", "/api/backtests/bt1", None), server.requests)
        self.assertIn("Final equity", out)


class FakeLiveServer:
    def __init__(self):
        self.orders = []
        self.posted = []
        self.polls = 0

    def post(self, path, body=None):
        if path == "/api/auth/login":
            return {"username": "u"}
        self.posted.append(body)
        order = {"id": f"o{len(self.posted)}", "symbol": body["symbol"], "side": body["side"],
                 "orderType": body["type"], "quantity": body["quantity"], "price": body.get("price"),
                 "status": "EXECUTING", "filledQuantity": 0, "remainingQuantity": body["quantity"],
                 "executedPrice": None}
        self.orders.append(order)
        return order

    def get(self, path):
        if path.endswith("/book"):
            return {"depth": {"bids": [{"price": 99.9, "quantity": 5}], "asks": [{"price": 100.1, "quantity": 5}]},
                    "trades": [{"price": 100.0}]}
        if path == "/api/portfolio":
            return {"cashBalance": 100000, "availableCash": 99000, "totalPortfolioValue": 100000,
                    "realizedPnl": 0, "positions": []}
        if path == "/api/orders":
            self.polls += 1
            if self.polls >= 2:  # the order fills between polls
                for o in self.orders:
                    o.update(status="FILLED", filledQuantity=o["quantity"], remainingQuantity=0, executedPrice=100.1)
            return list(self.orders)
        raise AssertionError(path)

    def delete(self, path):
        pass


class LiveRunnerTest(unittest.TestCase):

    def test_live_loop_places_orders_and_reports_fills(self):
        class OneBuy(Strategy):
            def __init__(self):
                self.fills = []

            def on_tick(self, ctx):
                if ctx.tick == 0:
                    ctx.buy("AAPL", 3, price=100.1, ioc=True)

            def on_fill(self, ctx, fill):
                self.fills.append((fill.quantity, fill.price))

        server = FakeLiveServer()
        t = [0.0]
        s = OneBuy()
        with redirect_stdout(io.StringIO()):
            run_live(s, "u", "p", duration=3, interval=1, http=server,
                     sleep=lambda dt: t.__setitem__(0, t[0] + dt), clock=lambda: t[0])
        self.assertEqual(server.posted[0], {"symbol": "AAPL", "side": "BUY", "type": "LIMIT", "quantity": 3,
                                             "timeInForce": "IOC", "price": 100.1})
        self.assertEqual(s.fills, [(3, 100.1)])

    def test_live_rejections_are_logged_not_raised(self):
        class Bad(Strategy):
            def on_tick(self, ctx):
                if ctx.tick == 0:
                    self.order = ctx.sell("AAPL", 5)

        class Refusing(FakeLiveServer):
            def post(self, path, body=None):
                if path == "/api/orders":
                    raise ApiError(400, "No position in AAPL to sell")
                return super().post(path, body)

        s = Bad()
        t = [0.0]
        with redirect_stdout(io.StringIO()):
            ctx = run_live(s, "u", "p", duration=1, interval=1, http=Refusing(),
                           sleep=lambda dt: t.__setitem__(0, t[0] + dt), clock=lambda: t[0])
        self.assertEqual(s.order.rejected, "No position in AAPL to sell")
        self.assertTrue(any("No position" in line for line in ctx._logs))


class ContextTest(unittest.TestCase):

    def test_market_derived_prices(self):
        m = Market("AAPL", bid=99.0, ask=101.0, last=100.5)
        self.assertEqual(m.mid, 100.0)
        self.assertEqual(m.spread, 2.0)
        self.assertEqual(Market("AAPL", last=100.5).price, 100.5)
        self.assertIsNone(Market("AAPL").price)

    def test_every_order_type_maps_to_both_apis(self):
        from exchange_sim.live import _live_order
        from exchange_sim.backtest import _action
        ctx = Context()
        cases = {
            "MARKET": ctx.buy("AAPL", 1),
            "LIMIT": ctx.buy("AAPL", 1, price=100),
            "IOC": ctx.buy("AAPL", 1, price=100, ioc=True),
            "FOK": ctx.sell("AAPL", 1, price=100, fok=True),
            "STOP": ctx.sell("AAPL", 1, stop=95),
            "STOP_LIMIT": ctx.sell("AAPL", 1, price=94.5, stop=95),
        }
        for t, o in cases.items():
            self.assertEqual(o.type, t)
        self.assertEqual(_action(cases["STOP_LIMIT"])["stopPrice"], 95)
        self.assertEqual(_live_order(cases["FOK"]), {"symbol": "AAPL", "side": "SELL", "type": "LIMIT",
                                                     "quantity": 1, "timeInForce": "FOK", "price": 100})
        self.assertEqual(_live_order(cases["STOP"])["type"], "STOP")
        with self.assertRaises(ValueError):
            ctx.buy("AAPL", 1, ioc=True)
        with self.assertRaises(ValueError):
            ctx.buy("AAPL", 1, price=100, ioc=True, stop=99)

    def test_market_phase(self):
        self.assertTrue(Market("AAPL").is_open)
        self.assertFalse(Market("AAPL", phase="HALTED").is_open)
        self.assertFalse(Market("AAPL", phase="OPENING_AUCTION").is_open)

    def test_order_types(self):
        ctx = Context()
        self.assertEqual(ctx.buy("AAPL", 5).type, "MARKET")
        self.assertEqual(ctx.buy("AAPL", 5, price=10).type, "LIMIT")
        self.assertEqual(ctx.sell("AAPL", 5.9, price=10, ioc=True).type, "IOC")
        self.assertEqual(ctx._pending[-1].quantity, 5.0)  # whole shares

    def test_history_records_one_price_per_callback(self):
        ctx = Context()
        ctx._markets = {"AAPL": Market("AAPL", bid=99, ask=101)}
        ctx._record_prices()
        ctx._markets = {"AAPL": Market("AAPL", bid=100, ask=102)}
        ctx._record_prices()
        self.assertEqual(ctx.history("AAPL"), [100.0, 101.0])
        self.assertEqual(ctx.history("AAPL", 1), [101.0])


class ReportTest(unittest.TestCase):

    def test_sparkline(self):
        self.assertEqual(sparkline([1, 2, 3]), "▁▅█")
        self.assertEqual(len(sparkline(list(range(500)), width=40)), 40)
        self.assertEqual(sparkline([]), "")

    def test_report_handles_missing_values(self):
        m = dict(METRICS, sharpe=None, annualVolatilityPct=None, winRatePct=None, buyAndHoldReturnPct={})
        text = format_report(m, seed=7)
        self.assertIn("seed 7", text)
        self.assertIn("—", text)

    def test_report_shows_fees_or_marks_pre_fee_results(self):
        self.assertIn("Fees paid", format_report(dict(METRICS, feesPaid=12.5)))
        self.assertIn("12.50", format_report(dict(METRICS, feesPaid=12.5)))
        old = dict(METRICS)
        old.pop("feesPaid", None)
        self.assertIn("pre-fees", format_report(old))


if __name__ == "__main__":
    unittest.main()
