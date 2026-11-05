"""Trend following: hold AAPL while the fast moving average is above the slow one, else stay in cash."""
from exchange_sim import Strategy


class SmaCrossover(Strategy):
    symbols = ["AAPL"]
    every = 20          # decide every 5 simulated seconds
    fast, slow = 12, 48 # in decisions, i.e. 1 minute vs 4 minutes
    size = 200          # shares per position

    def on_tick(self, ctx):
        prices = ctx.history("AAPL")
        if len(prices) < self.slow or ctx.open_orders:
            return
        fast = sum(prices[-self.fast:]) / self.fast
        slow = sum(prices[-self.slow:]) / self.slow
        held = ctx.position("AAPL")

        if fast > slow * 1.0005 and held == 0:
            ctx.buy("AAPL", self.size)
            ctx.log(f"uptrend: fast {fast:.2f} > slow {slow:.2f}, buying {self.size}")
        elif fast < slow * 0.9995 and held > 0:
            ctx.sell("AAPL", held)
            ctx.log(f"downtrend: fast {fast:.2f} < slow {slow:.2f}, selling {held:.0f}")


if __name__ == "__main__":
    from exchange_sim import run_backtest
    run_backtest(SmaCrossover(), seed=42)
