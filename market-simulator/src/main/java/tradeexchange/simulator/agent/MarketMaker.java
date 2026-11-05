package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.Random;

/**
 * Keeps a bid and an ask resting around the current price, earning the spread.
 * Leans its quotes against its inventory (long: quotes lower to sell more; short: higher)
 * and stops quoting one side when the position limit is reached. Provides most of the
 * liquidity that a user's MARKET order trades against.
 */
public class MarketMaker extends Agent {

    final int halfSpreadTicks;
    final int requoteTicks;
    final double maxInventory;
    final double skewTicksPerUnit;
    final int minSize;
    final int maxSize;
    final double flowTicksPerShare;
    final double maxFlowShiftTicks;

    public MarketMaker(String id, Random rng) {
        super(id, rng);
        this.halfSpreadTicks = between(2, 5);
        this.requoteTicks = 2;
        this.maxInventory = 400;
        this.skewTicksPerUnit = 0.02;   // 50 shares of inventory shift quotes by one tick
        this.minSize = 20;
        this.maxSize = 100;
        // adverse selection: persistent one-sided aggressive flow suggests someone knows more,
        // so lean quotes in its direction (this is what moves prices after news)
        // kept small on purpose: quotes are re-anchored on prices that already include this
        // shift, so the effect compounds — too strong and the market runs away from value
        this.flowTicksPerShare = 0.005 + rng.nextDouble() * 0.01;
        this.maxFlowShiftTicks = 20;
    }

    @Override
    public String type() {
        return "market-maker";
    }

    @Override
    public void onTick(TickContext ctx, OrderSender out) {
        double flowShift = Math.max(-maxFlowShiftTicks,
                Math.min(maxFlowShiftTicks, ctx.view().signedFlow() * flowTicksPerShare));
        double ref = ctx.view().reference() + flowShift * ctx.tickSize();
        double inventory = account.position(ctx.symbol());
        double skew = inventory * skewTicksPerUnit * ctx.tickSize();

        // one-sided flow means someone may know more: quote wider to lose less to them
        double half = halfSpreadTicks + Math.min(10, Math.abs(ctx.view().signedFlow()) * 0.01);
        double bid = ctx.round(ref - half * ctx.tickSize() - skew);
        double ask = ctx.round(ref + half * ctx.tickSize() - skew);
        if (ask <= bid) ask = bid + ctx.tickSize();

        quote(ctx, out, Side.BUY, bid, inventory < maxInventory);
        quote(ctx, out, Side.SELL, ask, inventory > -maxInventory);
    }

    private void quote(TickContext ctx, OrderSender out, Side side, double price, boolean allowed) {
        var existing = working(ctx.symbol(), side);
        if (!allowed || price <= 0) {
            existing.forEach(o -> cancel(out, o));
            return;
        }
        boolean stale = existing.isEmpty()
                || existing.size() > 1
                || Math.abs(existing.get(0).price - price) >= requoteTicks * ctx.tickSize() - 1e-9;
        if (stale) {
            existing.forEach(o -> cancel(out, o));
            out.limit(this, ctx.symbol(), side, price, between(minSize, maxSize));
        }
    }
}
