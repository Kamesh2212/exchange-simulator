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
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.exchangeservice.rules.TradingPhase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

public class MatchingEngine {

    private final OrderBookManager orderBookManager;
    private final SequenceNumberGenerator sequenceNumberGenerator;
    private final MarketRules rules;
    private final SessionRules session;
    private final LongSupplier clock;   // epoch ms (or simulated ms in a backtest)

    /** An engine with no market rules, no fees, no auctions and no circuit breakers. */
    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator) {
        this(orderBookManager, sequenceNumberGenerator, MarketRules.NONE);
    }

    /** Market rules, continuous trading only (no auctions, no circuit breakers). */
    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator,
                          MarketRules rules) {
        this(orderBookManager, sequenceNumberGenerator, rules, SessionRules.NONE, System::currentTimeMillis);
    }

    /**
     * @param session opening auction and circuit-breaker settings
     * @param clock   the time in milliseconds; auctions end when {@link #onTime} sees it pass their end
     */
    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator,
                          MarketRules rules, SessionRules session, LongSupplier clock) {
        this.orderBookManager = orderBookManager;
        this.sequenceNumberGenerator = sequenceNumberGenerator;
        this.rules = rules == null ? MarketRules.NONE : rules;
        this.session = session == null ? SessionRules.NONE : session;
        this.clock = clock == null ? System::currentTimeMillis : clock;
    }

    public MarketRules getRules() {
        return rules;
    }

    public SessionRules getSessionRules() {
        return session;
    }

    public MatchResult process(Order order) {
        OrderBook book = orderBookManager.getOrCreate(order.getInstrumentId());
        long now = clock.getAsLong();
        start(book, now);

        if (isStop(order)) {
            return acceptStop(order, book, now);
        }
        String reason = rules.rejectReason(order, book.getLastTradePrice());
        if (reason != null) {
            return MatchResult.rejected(order, reason);
        }
        if (book.getPhase().isAuction()) {
            return collect(order, book, now);
        }

        MatchResult result = matchContinuous(order, book, now);
        if (result.hasTraded()) {
            result.addTriggered(fireStops(book, result.getTrades(), now));
        }
        return result;
    }

    private MatchResult matchContinuous(Order order, OrderBook book, long now) {
        MatchResult result = switch (effectiveType(order)) {
            case LIMIT -> processLimit(order, book);
            case MARKET -> processMarket(order, book);
            case IOC -> processIOC(order, book);
            case FOK -> processFOK(order, book);
            default -> MatchResult.rejected(order, "Unsupported order type");
        };
        if (result.hasTraded()) {
            checkCircuitBreaker(book, result.getTrades(), now);
        }
        return result;
    }

    // ------------------------------------------------------------------ stop orders

    private static boolean isStop(Order order) {
        return order.getType() == OrderType.STOP || order.getType() == OrderType.STOP_LIMIT;
    }

    /**
     * A STOP / STOP_LIMIT order waits, hidden, until a trade reaches its stop price (a BUY stop
     * at or above it, a SELL stop at or below), then is processed as a MARKET / LIMIT order.
     * If the market is already past the stop when it arrives, it fires at once.
     */
    private MatchResult acceptStop(Order order, OrderBook book, long now) {
        BigDecimal stop = order.getStopPrice();
        if (stop == null || stop.signum() <= 0) {
            return MatchResult.rejected(order, order.getType() + " orders need a stop price greater than zero");
        }
        if (rules.tickSize() != null && stop.remainder(rules.tickSize()).signum() != 0) {
            return MatchResult.rejected(order, "Stop price " + stop.stripTrailingZeros().toPlainString()
                    + " is not a multiple of the tick size " + rules.tickSize().stripTrailingZeros().toPlainString());
        }
        if (order.getType() == OrderType.STOP_LIMIT && order.getPrice() == null) {
            return MatchResult.rejected(order, "STOP_LIMIT orders need a limit price");
        }
        if (order.getType() == OrderType.STOP) {
            order.setPrice(null);   // becomes a MARKET order
        }
        // quantity, lot and tick now; the price band is checked when it fires, against the price then
        String reason = rules.rejectReason(order, null);
        if (reason != null) {
            return MatchResult.rejected(order, reason);
        }

        BigDecimal last = book.getLastTradePrice();
        if (!book.getPhase().isAuction() && last != null && triggers(order, last, last)) {
            MatchResult result = fire(order, book, now);
            if (result.hasTraded()) result.addTriggered(fireStops(book, result.getTrades(), now));
            return result;
        }
        book.addStop(order);
        return MatchResult.accepted(order, new ArrayList<>());
    }

    private static boolean triggers(Order stop, BigDecimal low, BigDecimal high) {
        return stop.getSide() == OrderSide.BUY
                ? high.compareTo(stop.getStopPrice()) >= 0
                : low.compareTo(stop.getStopPrice()) <= 0;
    }

    /** The stop order as the MARKET / LIMIT order it becomes when triggered, then matched. */
    private MatchResult fire(Order stop, OrderBook book, long now) {
        Order live = new Order();
        live.setOrderId(stop.getOrderId());
        live.setClientId(stop.getClientId());
        live.setInstrumentId(stop.getInstrumentId());
        live.setSide(stop.getSide());
        live.setType(stop.getType() == OrderType.STOP ? OrderType.MARKET : OrderType.LIMIT);
        live.setTimeInForce(stop.getTimeInForce());
        live.setPrice(stop.getType() == OrderType.STOP ? null : stop.getPrice());
        live.setStopPrice(stop.getStopPrice());
        live.setQuantity(stop.getQuantity());
        live.setRemainingQty(stop.getRemainingQty());
        live.setSequenceNumber(stop.getSequenceNumber());
        live.setReceivedAt(stop.getReceivedAt());

        String reason = rules.rejectReason(live, book.getLastTradePrice());
        return reason != null ? MatchResult.rejected(live, reason) : matchContinuous(live, book, now);
    }

    /**
     * Fires every waiting stop the prices in {@code trades} reached, oldest first; their own trades
     * can reach more stops (a cascade). Stops stay put while the instrument is halted.
     */
    private List<MatchResult> fireStops(OrderBook book, List<Trade> trades, long now) {
        List<MatchResult> fired = new ArrayList<>();
        if (book.stops().isEmpty() || trades.isEmpty()) return fired;
        BigDecimal low = null, high = null;
        for (Trade t : trades) {
            low = low == null || t.getExecutionPrice().compareTo(low) < 0 ? t.getExecutionPrice() : low;
            high = high == null || t.getExecutionPrice().compareTo(high) > 0 ? t.getExecutionPrice() : high;
        }
        while (!book.getPhase().isAuction()) {
            Order next = null;
            for (Order s : book.stops()) {
                if (triggers(s, low, high)) { next = s; break; }
            }
            if (next == null) break;
            book.removeStop(next.getOrderId());
            MatchResult r = fire(next, book, now);
            fired.add(r);
            for (Trade t : r.getTrades()) {
                if (t.getExecutionPrice().compareTo(low) < 0) low = t.getExecutionPrice();
                if (t.getExecutionPrice().compareTo(high) > 0) high = t.getExecutionPrice();
            }
        }
        return fired;
    }

    // ------------------------------------------------------------------ phases and auctions

    /** A new instrument opens with an auction (if configured), so trading starts from a full book. */
    private void start(OrderBook book, long now) {
        if (book.isStarted()) return;
        if (session.openingAuctionMs() > 0) {
            book.setPhase(TradingPhase.OPENING_AUCTION, now + session.openingAuctionMs(), null);
        } else {
            book.setPhase(TradingPhase.CONTINUOUS, 0, null);
        }
    }

    /**
     * During an auction, LIMIT orders rest without trading; orders that must trade at once
     * (MARKET, IOC, FOK) can't, so they are rejected with when trading resumes.
     */
    private MatchResult collect(Order order, OrderBook book, long now) {
        OrderType type = effectiveType(order);
        if (order.getPrice() == null || type == OrderType.IOC || type == OrderType.FOK) {
            return MatchResult.rejected(order, phaseDescription(book, now)
                    + ": only LIMIT orders are accepted until then (they trade when the auction ends)");
        }
        book.addOrder(new OrderBookEntry(order));
        return MatchResult.accepted(order, new ArrayList<>());
    }

    /** E.g. "AAPL is halted (price moved 5.3% within 60 s) for another 95 s". */
    public String phaseDescription(OrderBook book, long now) {
        long seconds = Math.max(0, (book.getPhaseEndsAt() - now + 999) / 1000);
        return switch (book.getPhase()) {
            case OPENING_AUCTION -> book.getInstrumentId() + " is in its opening auction for another " + seconds + " s";
            case HALTED -> book.getInstrumentId() + " is halted (" + book.getPhaseReason() + ") for another " + seconds + " s";
            case CONTINUOUS -> book.getInstrumentId() + " is trading";
        };
    }

    /**
     * Circuit breaker: if this instrument's trades within the window span at least the
     * configured move (high vs low), pause trading and reopen later with an auction.
     */
    private void checkCircuitBreaker(OrderBook book, List<Trade> trades, long now) {
        if (!session.hasBreaker()) return;
        var window = book.recentPrices();
        for (Trade t : trades) window.addLast(new OrderBook.PricePoint(now, t.getExecutionPrice()));
        while (!window.isEmpty() && window.peekFirst().at() < now - session.breakerWindowMs()) window.removeFirst();

        BigDecimal low = null, high = null;
        for (OrderBook.PricePoint p : window) {
            if (low == null || p.price().compareTo(low) < 0) low = p.price();
            if (high == null || p.price().compareTo(high) > 0) high = p.price();
        }
        if (low == null || low.signum() <= 0) return;
        BigDecimal move = high.divide(low, 6, RoundingMode.HALF_UP).subtract(BigDecimal.ONE);
        if (move.compareTo(session.breakerMove()) >= 0) {
            String reason = "price moved " + move.movePointRight(2).setScale(1, RoundingMode.HALF_UP).toPlainString()
                    + "% within " + session.breakerWindowMs() / 1000 + " s, " + low.stripTrailingZeros().toPlainString()
                    + " to " + high.stripTrailingZeros().toPlainString();
            book.setPhase(TradingPhase.HALTED, now + session.haltMs(), reason);
            window.clear();
        }
    }

    /**
     * Ends every auction whose time is up: crossing orders trade at one price and the instrument
     * returns to continuous trading. Call regularly (the exchange does every 250 ms; a backtest
     * every tick). Returns one result per auction that ended, with its trades.
     */
    public List<AuctionResult> onTime(long now) {
        List<AuctionResult> out = new ArrayList<>();
        for (OrderBook book : orderBookManager.all()) {
            if (book.getPhase().isAuction() && now >= book.getPhaseEndsAt()) {
                out.add(uncross(book, now));
            }
        }
        return out;
    }

    /** The current time on the engine's clock. */
    public long now() {
        return clock.getAsLong();
    }

    /** What the auction in {@code instrumentId} would trade at now, or null (not in an auction, or nothing crosses). */
    public Uncross indicative(String instrumentId) {
        OrderBook book = orderBookManager.get(instrumentId);
        if (book == null || !book.getPhase().isAuction()) return null;
        return Uncross.compute(book, book.getLastTradePrice());
    }

    private AuctionResult uncross(OrderBook book, long now) {
        TradingPhase ended = book.getPhase();
        Uncross u = Uncross.compute(book, book.getLastTradePrice());
        List<Trade> trades = new ArrayList<>();
        if (u != null) {
            BigDecimal p = u.price();
            while (true) {
                PriceLevel bidLevel = book.getBestBid();
                PriceLevel askLevel = book.getBestAsk();
                if (bidLevel == null || askLevel == null
                        || bidLevel.price.compareTo(p) < 0 || askLevel.price.compareTo(p) > 0) break;
                OrderBookEntry buyer = bidLevel.peek();
                OrderBookEntry seller = askLevel.peek();
                BigDecimal qty = buyer.getRemainingQty().min(seller.getRemainingQty());

                buyer.fill(qty, p);
                seller.fill(qty, p);
                bidLevel.reduceTotal(qty);
                askLevel.reduceTotal(qty);
                // nobody took liquidity in an auction: both sides pay the maker rate
                trades.add(new Trade(sequenceNumberGenerator.nextTradeSequence(), book.getInstrumentId(), p, qty,
                        snapshot(buyer, rules.fee(qty, p, true)),
                        snapshot(seller, rules.fee(qty, p, true))));
                if (buyer.isFilled()) book.removeFilledHead(bidLevel);
                if (seller.isFilled()) book.removeFilledHead(askLevel);
            }
            book.setLastTradePrice(p);
        }
        book.setPhase(TradingPhase.CONTINUOUS, 0, null);
        book.recentPrices().clear();
        if (u != null) book.recentPrices().addLast(new OrderBook.PricePoint(now, u.price()));
        // the reopening price can set off stops that waited through the auction
        List<MatchResult> triggered = fireStops(book, trades, now);
        return new AuctionResult(book.getInstrumentId(), ended,
                u == null ? null : u.price(), u == null ? BigDecimal.ZERO : u.volume(), trades, triggered);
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
            return MatchResult.rejected(order, "FOK order cannot be filled completely: rejected, nothing traded");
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
        OrderBookEntry resting = book.cancelOrder(orderId);
        if (resting != null) return java.util.Optional.of(resting);
        Order stop = book.removeStop(orderId);   // a stop order still waiting for its trigger
        return stop == null ? java.util.Optional.empty() : java.util.Optional.of(new OrderBookEntry(stop));
    }
}
