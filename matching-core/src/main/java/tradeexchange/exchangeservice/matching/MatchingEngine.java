package tradeexchange.exchangeservice.matching;

import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.OrderBookEntry;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.orderbook.PriceLevel;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.rules.MarketRules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class MatchingEngine {

    private final OrderBookManager orderBookManager;
    private final SequenceNumberGenerator sequenceNumberGenerator;
    private final MarketRules rules;

    /** An engine with no market rules and no fees. */
    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator) {
        this(orderBookManager, sequenceNumberGenerator, MarketRules.NONE);
    }

    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator,
                          MarketRules rules) {
        this.orderBookManager = orderBookManager;
        this.sequenceNumberGenerator = sequenceNumberGenerator;
        this.rules = rules == null ? MarketRules.NONE : rules;
    }

    public MarketRules getRules() {
        return rules;
    }

    public MatchResult process(Order order) {
        OrderBook book = orderBookManager.getOrCreate(order.getInstrumentId());

        String reason = rules.rejectReason(order, book.getLastTradePrice());
        if (reason != null) {
            return MatchResult.rejected(order, reason);
        }

        return switch (effectiveType(order)) {
            case LIMIT -> processLimit(order, book);
            case MARKET -> processMarket(order, book);
            case IOC -> processIOC(order, book);
            case FOK -> processFOK(order, book);
            default -> MatchResult.rejected(order, "Unsupported order type");
        };
    }

    // FIX carries IOC/FOK as TimeInForce (tag 59) on a LIMIT/MARKET order, while the engine
    // models them as OrderType. Honour either representation so IOC/FOK never rest in the book.
    private OrderType effectiveType(Order order) {
        OrderType type = order.getType();
        if (type != OrderType.LIMIT && type != OrderType.MARKET) {
            return type;
        }
        if (order.getTimeInForce() == TimeInForce.IOC) return OrderType.IOC;
        if (order.getTimeInForce() == TimeInForce.FOK) return OrderType.FOK;
        return type;
    }

    /**
     * The worst price this order may trade at: its own limit, or for an order without a price
     * (MARKET, or IOC/FOK sent as market) the MARKET protection limit around the reference price
     * when it arrives — the last trade, or the best opposite price if the instrument has not
     * traded yet. Null means no limit at all (no protection configured).
     */
    private BigDecimal priceLimit(Order order, OrderBook book) {
        if (order.getPrice() != null) return order.getPrice();
        BigDecimal reference = book.getLastTradePrice();
        if (reference == null) {
            reference = order.getSide() == OrderSide.BUY ? book.getBestAskPrice() : book.getBestBidPrice();
        }
        return rules.marketProtectionLimit(order.getSide(), reference);
    }

    private MatchResult processLimit(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);

        matchAgainstBook(order, entry, order.getPrice(), book, trades);

        if (entry.isFilled()) {
            return MatchResult.filled(order, trades);
        }

        // rest remaining quantity in book
        book.addOrder(entry);
        if (trades.isEmpty()) {
            return MatchResult.accepted(order, trades);
        }
        return MatchResult.partialFill(order, trades);
    }

    private MatchResult processMarket(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);
        BigDecimal limit = priceLimit(order, book);

        matchAgainstBook(order, entry, limit, book, trades);

        if (entry.isFilled()) {
            return MatchResult.filled(order, trades);
        }
        // market orders don't rest — cancel whatever couldn't fill
        return trades.isEmpty()
                ? MatchResult.rejected(order, noLiquidityReason(order, book, limit))
                : MatchResult.partialFillRemainderCancelled(order, trades);
    }

    private MatchResult processIOC(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);
        BigDecimal limit = priceLimit(order, book);

        matchAgainstBook(order, entry, limit, book, trades);

        // IOC — never rests, cancel remainder
        if (entry.isFilled()) {
            return MatchResult.filled(order, trades);
        }
        return trades.isEmpty()
                ? MatchResult.rejected(order, noLiquidityReason(order, book, limit))
                : MatchResult.partialFillRemainderCancelled(order, trades);
    }

    private MatchResult processFOK(Order order, OrderBook book) {
        BigDecimal limit = priceLimit(order, book);
        // check if full quantity can be filled BEFORE touching the book
        if (!canFullyFill(order, limit, book)) {
            return MatchResult.rejected(order, "Cannot fully fill — FOK rejected");
        }

        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);
        matchAgainstBook(order, entry, limit, book, trades);
        return MatchResult.filled(order, trades);
    }

    // a book with orders on the other side, all beyond the protection limit, is not the same
    // as an empty book — say which, so the user knows why their MARKET order did nothing
    private String noLiquidityReason(Order order, OrderBook book, BigDecimal limit) {
        boolean isBuy = order.getSide() == OrderSide.BUY;
        PriceLevel best = isBuy ? book.getBestAsk() : book.getBestBid();
        if (best != null && order.getPrice() == null && limit != null) {
            return "No liquidity within the MARKET protection limit " + limit.stripTrailingZeros().toPlainString()
                    + " (best " + (isBuy ? "ask " : "bid ") + best.price.stripTrailingZeros().toPlainString() + ")";
        }
        return "No liquidity";
    }

    // core matching loop — shared by all order types
    private static Trade.FillState snapshot(OrderBookEntry e, BigDecimal fee) {
        return new Trade.FillState(e.orderId, e.clientId, e.side,
                e.getCumQty(), e.getRemainingQty(), e.getAvgPx(), fee);
    }

    private void matchAgainstBook(Order order, OrderBookEntry taker, BigDecimal limit,
                                  OrderBook book, List<Trade> trades) {
        try {
            matchLoop(taker, limit, book, trades);
        } finally {
            // keep the Order (used for reporting) in sync with what actually filled
            order.setRemainingQty(taker.getRemainingQty());
        }
    }

    /** @param limit the worst price the taker accepts; null = any price */
    private void matchLoop(OrderBookEntry taker, BigDecimal limit, OrderBook book, List<Trade> trades) {
        boolean isBuy = taker.side == OrderSide.BUY;
        while (!taker.isFilled()) {
            PriceLevel bestLevel = isBuy ? book.getBestAsk() : book.getBestBid();

            if (bestLevel == null) break;

            if (limit != null) {
                boolean priceMatches = isBuy
                        ? limit.compareTo(bestLevel.price) >= 0
                        : limit.compareTo(bestLevel.price) <= 0;
                if (!priceMatches) break;
            }

            OrderBookEntry maker = bestLevel.peek();
            if (maker == null) break;

            BigDecimal fillQty = taker.getRemainingQty().min(maker.getRemainingQty());

            BigDecimal execPrice = maker.price;   // execution always at maker price

            // reduce quantities first so the trade snapshots post-fill state
            taker.fill(fillQty, execPrice);
            maker.fill(fillQty, execPrice);
            bestLevel.reduceTotal(fillQty);

            trades.add(new Trade(
                    sequenceNumberGenerator.nextTradeSequence(),
                    book.getInstrumentId(),
                    execPrice,
                    fillQty,
                    snapshot(taker, rules.fee(fillQty, execPrice, false)),
                    snapshot(maker, rules.fee(fillQty, execPrice, true))
            ));
            book.setLastTradePrice(execPrice);

            // if maker fully filled, remove from book
            if (maker.isFilled()) {
                book.removeFilledHead(bestLevel);
            }
        }
    }

    // FOK pre-check — walks the book without modifying it
    private boolean canFullyFill(Order order, BigDecimal limit, OrderBook book) {
        boolean isBuy = order.getSide() == OrderSide.BUY;
        BigDecimal remaining = order.getQuantity();

        List<PriceLevel> levels = isBuy ? book.getAskLevels() : book.getBidLevels();

        for (PriceLevel level : levels) {
            // price boundary: the order's limit, or the MARKET protection limit (null = none)
            if (limit != null) {
                boolean priceOk = isBuy
                        ? limit.compareTo(level.price) >= 0
                        : limit.compareTo(level.price) <= 0;
                if (!priceOk) break;
            }
            remaining = remaining.subtract(level.getTotalQuantity());
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) return true;
        }
        return false;
    }

    public OrderBook getBook(String instrumentId) {
        return orderBookManager.get(instrumentId);
    }

    /** @return the cancelled resting order, or empty if it was not in the book (filled, unknown, already cancelled) */
    public java.util.Optional<OrderBookEntry> cancel(String orderId, String instrumentId) {
        OrderBook book = orderBookManager.get(instrumentId);
        if (book == null) return java.util.Optional.empty();
        return java.util.Optional.ofNullable(book.cancelOrder(orderId));
    }
}
