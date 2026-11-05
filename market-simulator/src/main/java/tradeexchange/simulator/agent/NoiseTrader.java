package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.Random;

/**
 * Trades for no informational reason (think retail flow): every so often it buys or sells a
 * small random amount, sometimes at market, mostly with a limit order scattered around the
 * current price. Stale limit orders are cancelled. Creates everyday volume and noise.
 */
public class NoiseTrader extends Agent {

    final double activity;      // probability of acting on a tick, per instrument
    final double marketShare;   // share of actions sent as MARKET orders
    final int maxAgeTicks;

    public NoiseTrader(String id, Random rng) {
        super(id, rng);
        this.activity = 0.03 + rng.nextDouble() * 0.07;
        this.marketShare = 0.2;
        this.maxAgeTicks = 40;
    }

    @Override
    public String type() {
        return "noise";
    }

    @Override
    public void onTick(TickContext ctx, OrderSender out) {
        for (OpenOrder o : working(ctx.symbol())) {
            if (ctx.tick() - o.placedTick > maxAgeTicks) cancel(out, o);
        }
        if (rng.nextDouble() >= activity) return;

        Side side = rng.nextBoolean() ? Side.BUY : Side.SELL;
        int qty = between(1, 30);
        if (rng.nextDouble() < marketShare) {
            out.market(this, ctx.symbol(), side, qty);
        } else {
            double price = ctx.round(ctx.view().reference() + rng.nextGaussian() * 4 * ctx.tickSize());
            if (price > 0) out.limit(this, ctx.symbol(), side, price, qty);
        }
    }
}
