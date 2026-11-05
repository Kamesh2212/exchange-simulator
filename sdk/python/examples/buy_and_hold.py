"""Baseline: invest the cash in AAPL at the start and hold it. Anything clever should beat this.

A big market order often only partly fills against the visible book (the rest is cancelled),
so this keeps buying until it is (nearly) fully invested.
"""
from exchange_sim import Strategy


class BuyAndHold(Strategy):
    symbols = ["AAPL"]
    every = 20  # check every 5 simulated seconds; after investing there's nothing to do

    def on_tick(self, ctx):
        m = ctx.market("AAPL")
        if ctx.open_orders or not m.ask:
            return
        # MARKET buys reserve price + 10%, plus the 0.10% taker fee
        qty = int(ctx.available_cash * 0.98 / (m.ask * 1.1 * 1.001))
        if qty * m.ask >= ctx.equity * 0.02:                    # stop once ~all invested
            ctx.buy("AAPL", qty)
            ctx.log(f"buying {qty} AAPL at market (ask {m.ask:.2f})")


if __name__ == "__main__":
    from exchange_sim import run_backtest
    run_backtest(BuyAndHold(), seed=42)
