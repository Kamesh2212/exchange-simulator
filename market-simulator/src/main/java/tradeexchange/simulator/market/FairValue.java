package tradeexchange.simulator.market;

import java.util.Random;

/**
 * The hidden "true value" of an instrument. Each tick it takes a small log-normal step
 * (geometric Brownian motion); occasionally a news event jumps it by up to maxMovePct.
 * Only informed traders see it — everyone else only sees the order book and trades.
 */
public class FairValue {

    private final double volatilityPerTick;
    private double value;

    public FairValue(double initial, double volatilityPerTick) {
        this.value = initial;
        this.volatilityPerTick = volatilityPerTick;
    }

    public double step(Random rng) {
        double z = rng.nextGaussian();
        value *= Math.exp(volatilityPerTick * z - 0.5 * volatilityPerTick * volatilityPerTick);
        return value;
    }

    /** Applies a news shock, e.g. +2.5 for a 2.5% jump. */
    public void jump(double pct) {
        value *= 1 + pct / 100.0;
    }

    public double get() {
        return value;
    }
}
