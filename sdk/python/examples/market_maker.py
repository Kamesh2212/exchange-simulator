"""A tiny market maker: rest a bid and an ask around the mid and earn the spread.

Shows resting LIMIT orders, cancels and fills. Quotes are re-centred when the mid moves,
and one side stops quoting when inventory reaches the limit.

Spoiler: this naive version LOSES money. It quotes inside the simulated market makers and gets
"picked off" — the informed traders buy from it just before prices rise and sell to it just
before they fall (adverse selection). Ideas to improve it: quote wider when the price is moving,
lean harder against inventory, stop quoting right after a big trade.
"""
from exchange_sim import Strategy


class SpreadCapture(Strategy):
    symbols = ["AAPL"]
    every = 4
    half_spread = 0.03
    size = 20
    max_inventory = 200

    def on_start(self, ctx):
        self.quoted_mid = None

    def on_tick(self, ctx):
        m = ctx.market("AAPL")
        if m.mid is None:
            return
        inventory = ctx.position("AAPL")
        moved = self.quoted_mid is None or abs(m.mid - self.quoted_mid) >= 0.02
        if not moved and ctx.open_orders:
            return

        ctx.cancel_all("AAPL")
        skew = inventory / self.max_inventory * self.half_spread  # lean against inventory
        if inventory < self.max_inventory:
            ctx.buy("AAPL", self.size, price=round(m.mid - self.half_spread - skew, 2))
        if inventory >= self.size:
            ctx.sell("AAPL", self.size, price=round(m.mid + self.half_spread - skew, 2))
        self.quoted_mid = m.mid

    def on_fill(self, ctx, fill):
        ctx.log(f"{fill.side} {fill.quantity:.0f} @ {fill.price:.2f} -> inventory {ctx.position('AAPL'):.0f}")


if __name__ == "__main__":
    from exchange_sim import run_backtest
    run_backtest(SpreadCapture(), seed=42)
