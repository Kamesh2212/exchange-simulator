package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.Random;

/**
 * Trend follower: buys when the short-term average trade price rises above the long-term
 * one, sells when it falls below. Amplifies moves, which creates trends and overshoots.
 */
public class MomentumTrader extends Agent {

    final int shortWindow;
    final int longWindow;
    final double threshold;
    final double maxPosition;
    final int cooldownTicks;
    // per instrument: a shared timer let the first symbol in the list starve the others
    private final java.util.Map<String, Long> lastActionTick = new java.util.HashMap<>();

    public MomentumTrader(String id, Random rng) {
        super(id, rng);
        this.shortWindow = between(5, 10);
        this.longWindow = between(30, 50);
        this.threshold = 0.0005 + rng.nextDouble() * 0.0015;
        this.maxPosition = 200;
        this.cooldownTicks = between(6, 12);
    }

    @Override
    public String type() {
        return "momentum";
    }

    @Override
    public void onTick(TickContext ctx, OrderSender out) {
        if (ctx.tick() - lastActionTick.getOrDefault(ctx.symbol(), -1_000L) < cooldownTicks) return;
        double fast = ctx.view().movingAverage(shortWindow);
        double slow = ctx.view().movingAverage(longWindow);
        if (Double.isNaN(fast) || Double.isNaN(slow)) return;

        double signal = (fast - slow) / slow;
        double position = account.position(ctx.symbol());
        int qty = between(10, 40);

        if (signal > threshold && position + qty <= maxPosition && !Double.isNaN(ctx.view().bestAsk())) {
            out.ioc(this, ctx.symbol(), Side.BUY, ctx.round(ctx.view().bestAsk() + 3 * ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        } else if (signal < -threshold && position - qty >= -maxPosition && !Double.isNaN(ctx.view().bestBid())) {
            out.ioc(this, ctx.symbol(), Side.SELL, ctx.round(ctx.view().bestBid() - 3 * ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        }
    }
}
