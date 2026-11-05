"""Baseline: spend ~95% of the cash on AAPL at the start and hold it. Anything clever should beat this."""
from exchange_sim import Strategy


class BuyAndHold(Strategy):
    symbols = ["AAPL"]
    every = 240  # nothing to do after the start: check once a simulated minute

    def on_tick(self, ctx):
        m = ctx.market("AAPL")
        if ctx.position("AAPL") == 0 and not ctx.open_orders and m.ask:
            qty = int(ctx.available_cash * 0.95 / (m.ask * 1.1))  # MARKET buys reserve price + 10%
            if qty > 0:
                ctx.buy("AAPL", qty)
                ctx.log(f"bought {qty} AAPL at market (ask {m.ask:.2f})")


if __name__ == "__main__":
    from exchange_sim import run_backtest
    run_backtest(BuyAndHold(), seed=42)
