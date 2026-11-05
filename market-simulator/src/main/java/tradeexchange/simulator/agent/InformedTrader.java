package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.Random;

/**
 * Knows the hidden fair value. Buys when the market offers below it and sells when the
 * market bids above it, by more than its required edge, and takes profit once the price
 * has converged. This is what pulls the traded price towards fair value (price discovery).
 */
public class InformedTrader extends Agent {

    final int edgeTicks;
    final double maxPosition;
    final int cooldownTicks;
    // per instrument: a shared timer let the first symbol in the list starve the others
    private final java.util.Map<String, Long> lastActionTick = new java.util.HashMap<>();

    public InformedTrader(String id, Random rng) {
        super(id, rng);
        this.edgeTicks = between(3, 8);
        // the market's anchor to fair value: needs enough capacity to absorb trend-following flow
        this.maxPosition = 3000;
        this.cooldownTicks = between(1, 3);
    }

    @Override
    public String type() {
        return "informed";
    }

    @Override
    public void onTick(TickContext ctx, OrderSender out) {
        if (ctx.tick() - lastActionTick.getOrDefault(ctx.symbol(), -1_000L) < cooldownTicks) return;
        double fv = ctx.fairValue();
        double edge = edgeTicks * ctx.tickSize();
        double ask = ctx.view().bestAsk();
        double bid = ctx.view().bestBid();
        double position = account.position(ctx.symbol());
        int qty = between(30, 100);

        if (!Double.isNaN(ask) && ask < fv - edge && position + qty <= maxPosition) {
            // cheap: buy up to just under fair value
            out.ioc(this, ctx.symbol(), Side.BUY, ctx.round(fv - ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        } else if (!Double.isNaN(bid) && bid > fv + edge && position - qty >= -maxPosition) {
            // rich: sell down to just over fair value
            out.ioc(this, ctx.symbol(), Side.SELL, ctx.round(fv + ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        } else if (position > 0 && !Double.isNaN(bid) && bid >= fv) {
            out.ioc(this, ctx.symbol(), Side.SELL, bid, Math.min(qty, position));   // take profit
            lastActionTick.put(ctx.symbol(), ctx.tick());
        } else if (position < 0 && !Double.isNaN(ask) && ask <= fv) {
            out.ioc(this, ctx.symbol(), Side.BUY, ask, Math.min(qty, -position));
            lastActionTick.put(ctx.symbol(), ctx.tick());
        }
    }
}
