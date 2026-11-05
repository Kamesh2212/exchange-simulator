package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.Random;

/**
 * Contrarian: when the last trade strays far from its longer-run average it bets on a
 * return, selling after a spike and buying after a dip. Dampens the overshoots that
 * momentum traders create.
 */
public class MeanReversionTrader extends Agent {

    final int window;
    final double threshold;
    final double maxPosition;
    final int cooldownTicks;
    // per instrument: a shared timer let the first symbol in the list starve the others
    private final java.util.Map<String, Long> lastActionTick = new java.util.HashMap<>();

    public MeanReversionTrader(String id, Random rng) {
        super(id, rng);
        this.window = between(40, 80);
        this.threshold = 0.002 + rng.nextDouble() * 0.003;
        this.maxPosition = 200;
        this.cooldownTicks = between(8, 16);
    }

    @Override
    public String type() {
        return "mean-reversion";
    }

    @Override
    public void onTick(TickContext ctx, OrderSender out) {
        if (ctx.tick() - lastActionTick.getOrDefault(ctx.symbol(), -1_000L) < cooldownTicks) return;
        double avg = ctx.view().movingAverage(window);
        double last = ctx.view().lastTrade();
        if (Double.isNaN(avg) || Double.isNaN(last)) return;

        double deviation = (last - avg) / avg;
        double position = account.position(ctx.symbol());
        int qty = between(10, 40);

        if (deviation > threshold && position - qty >= -maxPosition && !Double.isNaN(ctx.view().bestBid())) {
            out.ioc(this, ctx.symbol(), Side.SELL, ctx.round(ctx.view().bestBid() - ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        } else if (deviation < -threshold && position + qty <= maxPosition && !Double.isNaN(ctx.view().bestAsk())) {
            out.ioc(this, ctx.symbol(), Side.BUY, ctx.round(ctx.view().bestAsk() + ctx.tickSize()), qty);
            lastActionTick.put(ctx.symbol(), ctx.tick());
        }
    }
}
