package tradeexchange.exchangeservice.orderbook;

import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.rules.TradingPhase;

import java.math.BigDecimal;
import java.util.*;

public class OrderBook {

    private final String instrumentId;

    private final TreeMap<BigDecimal, PriceLevel> bids;
    private final TreeMap<BigDecimal, PriceLevel> asks;
    private final HashMap<String, OrderBookEntry> orderIndex;

    // price of the most recent trade in this instrument (null until it first trades);
    // the reference for price bands and MARKET order protection
    private BigDecimal lastTradePrice;

    public OrderBook(String instrumentId) {
        this.instrumentId = instrumentId;
        this.bids = new TreeMap<>(Comparator.reverseOrder());
        this.asks = new TreeMap<>();
        this.orderIndex = new HashMap<>();
    }

    public void addOrder(OrderBookEntry entry) {
        TreeMap<BigDecimal, PriceLevel> side = entry.side == OrderSide.BUY ? bids : asks;
        side.computeIfAbsent(entry.price, PriceLevel::new).addOrder(entry);
        orderIndex.put(entry.orderId, entry);
    }

    /** @return the cancelled resting entry, or null if the order is not (or no longer) in the book */
    public OrderBookEntry cancelOrder(String orderId) {
        OrderBookEntry entry = orderIndex.get(orderId);
        if (entry == null) return null;

        TreeMap<BigDecimal, PriceLevel> side = entry.side == OrderSide.BUY ? bids : asks;
        PriceLevel level = side.get(entry.price);
        if (level != null) {
            level.removeOrder(orderId);
            cleanEmptyLevel(side, entry.price);
        }
        orderIndex.remove(orderId);
        return entry;
    }

    // Called by the matching engine once the order at the head of a level is fully filled.
    // Removes it from the queue AND the order index, and drops the level if it is now empty.
    public void removeFilledHead(PriceLevel level) {
        OrderBookEntry head = level.poll();
        if (head == null) return;
        orderIndex.remove(head.orderId);
        TreeMap<BigDecimal, PriceLevel> side = head.side == OrderSide.BUY ? bids : asks;
        cleanEmptyLevel(side, level.price);
    }

    public int getOrderCount() {
        return orderIndex.size();
    }

    public PriceLevel getBestBid() {
        if (bids.isEmpty()) return null;
        return bids.firstEntry().getValue();
    }

    public PriceLevel getBestAsk() {
        if (asks.isEmpty()) return null;
        return asks.firstEntry().getValue();
    }

    public BigDecimal getBestBidPrice() {
        if (bids.isEmpty()) return null;
        return bids.firstKey();
    }

    public BigDecimal getBestAskPrice() {
        if (asks.isEmpty()) return null;
        return asks.firstKey();
    }



    // Returns ask levels sorted ascending by price (cheapest first for buy matching)
    public List<PriceLevel> getAskLevels() {
        return new ArrayList<>(asks.values());  // if asks is a TreeMap<BigDecimal, PriceLevel>
    }

    // Returns bid levels sorted descending by price (highest first for sell matching)
    public List<PriceLevel> getBidLevels() {
        return new ArrayList<>(bids.values());  // if bids is a TreeMap with reverseOrder()
    }

    /** Top {@code depth} levels per side: bids best (highest) first, asks best (lowest) first. */
    public List<PriceLevel> topBids(int depth) {
        return bids.values().stream().limit(depth).toList();
    }

    public List<PriceLevel> topAsks(int depth) {
        return asks.values().stream().limit(depth).toList();
    }

    public OrderBookEntry getEntry(String orderId) {
        return orderIndex.get(orderId);
    }

    private void cleanEmptyLevel(TreeMap<BigDecimal, PriceLevel> side, BigDecimal price) {
        PriceLevel level = side.get(price);
        if (level != null && level.isEmpty()) {
            side.remove(price);
        }
    }

    public String getInstrumentId() {
        return instrumentId;
    }

    public BigDecimal getLastTradePrice() {
        return lastTradePrice;
    }

    public void setLastTradePrice(BigDecimal lastTradePrice) {
        this.lastTradePrice = lastTradePrice;
    }

    // ------------------------------------------------------------------ trading phase

    private TradingPhase phase = TradingPhase.CONTINUOUS;
    private long phaseEndsAt;        // epoch ms when the current auction ends (auction phases only)
    private String phaseReason;      // why the instrument is halted
    private boolean started;         // the engine has set up this book's first phase

    // recent trade prices for the circuit breaker, oldest first
    public record PricePoint(long at, BigDecimal price) {}
    private final ArrayDeque<PricePoint> recentPrices = new ArrayDeque<>();

    public TradingPhase getPhase() { return phase; }
    public long getPhaseEndsAt() { return phaseEndsAt; }
    public String getPhaseReason() { return phaseReason; }
    public boolean isStarted() { return started; }

    public void setPhase(TradingPhase phase, long endsAt, String reason) {
        this.phase = phase;
        this.phaseEndsAt = phase.isAuction() ? endsAt : 0;
        this.phaseReason = reason;
        this.started = true;
    }

    public ArrayDeque<PricePoint> recentPrices() {
        return recentPrices;
    }

    // ------------------------------------------------------------------ stop orders

    // STOP / STOP_LIMIT orders waiting for their trigger, in arrival order; not part of the
    // visible book (nobody can trade against them until they fire)
    private final LinkedHashMap<String, tradeexchange.exchangeservice.domain.Order> stops = new LinkedHashMap<>();

    public void addStop(tradeexchange.exchangeservice.domain.Order order) {
        stops.put(order.getOrderId(), order);
    }

    public tradeexchange.exchangeservice.domain.Order removeStop(String orderId) {
        return stops.remove(orderId);
    }

    public boolean hasStop(String orderId) {
        return stops.containsKey(orderId);
    }

    /** Waiting stop orders, oldest first. */
    public Collection<tradeexchange.exchangeservice.domain.Order> stops() {
        return stops.values();
    }}
