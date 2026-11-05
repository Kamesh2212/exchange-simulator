"""Mean reversion: buy when AAPL is unusually far below its recent average, sell once it recovers."""
import statistics

from exchange_sim import Strategy


class MeanReversion(Strategy):
    symbols = ["AAPL"]
    every = 8           # decide every 2 simulated seconds
    window = 150        # ~5 minutes of decisions
    entry_z = -2.0      # buy when price is 2 standard deviations below the mean
    size = 200

    def on_tick(self, ctx):
        prices = ctx.history("AAPL", self.window)
        if len(prices) < self.window or ctx.open_orders:
            return
        mean = statistics.fmean(prices)
        sd = statistics.pstdev(prices)
        if sd == 0:
            return
        z = (prices[-1] - mean) / sd
        held = ctx.position("AAPL")

        if held == 0 and z < self.entry_z:
            ctx.buy("AAPL", self.size)
            ctx.log(f"z={z:.2f}: price {prices[-1]:.2f} far below mean {mean:.2f}, buying")
        elif held > 0 and z > 0:
            ctx.sell("AAPL", held)
            ctx.log(f"z={z:.2f}: back above the mean, selling")


if __name__ == "__main__":
    from exchange_sim import run_backtest
    run_backtest(MeanReversion(), seed=42)
