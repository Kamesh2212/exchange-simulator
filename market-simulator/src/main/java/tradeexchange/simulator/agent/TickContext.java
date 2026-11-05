package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.MarketView;

/**
 * What an agent gets on each tick for one instrument. {@code fairValue} is the hidden true
 * value — only informed traders are supposed to look at it.
 */
public record TickContext(String symbol, MarketView view, double tickSize, double fairValue, long tick) {

    public double round(double price) {
        return Math.round(price / tickSize) * tickSize;
    }
}
