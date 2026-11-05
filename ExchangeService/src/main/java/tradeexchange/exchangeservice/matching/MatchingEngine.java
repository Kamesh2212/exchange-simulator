package tradeexchange.exchangeservice.matching;

import org.springframework.stereotype.Component;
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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Component
public class MatchingEngine {

    private final OrderBookManager orderBookManager;
    private final SequenceNumberGenerator sequenceNumberGenerator;

    public MatchingEngine(OrderBookManager orderBookManager,
                          SequenceNumberGenerator sequenceNumberGenerator) {
        this.orderBookManager = orderBookManager;
        this.sequenceNumberGenerator = sequenceNumberGenerator;
    }

    public MatchResult process(Order order) {
        OrderBook book = orderBookManager.getOrCreate(order.getInstrumentId());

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

    private MatchResult processLimit(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);

        matchAgainstBook(order, entry, book, trades);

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

        matchAgainstBook(order, entry, book, trades);

        if (entry.isFilled()) {
            return MatchResult.filled(order, trades);
        }
        // market orders don't rest — cancel whatever couldn't fill
        return trades.isEmpty()
                ? MatchResult.rejected(order, "No liquidity")
                : MatchResult.partialFillRemainderCancelled(order, trades);
    }

    private MatchResult processIOC(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);

        matchAgainstBook(order, entry, book, trades);

        // IOC — never rests, cancel remainder
        if (entry.isFilled()) {
            return MatchResult.filled(order, trades);
        }
        return trades.isEmpty()
                ? MatchResult.rejected(order, "No liquidity")
                : MatchResult.partialFillRemainderCancelled(order, trades);
    }

    private MatchResult processFOK(Order order, OrderBook book) {
        // check if full quantity can be filled BEFORE touching the book
        if (!canFullyFill(order, book)) {
            return MatchResult.rejected(order, "Cannot fully fill — FOK rejected");
        }

        List<Trade> trades = new ArrayList<>();
        OrderBookEntry entry = new OrderBookEntry(order);
        matchAgainstBook(order, entry, book, trades);
        return MatchResult.filled(order, trades);
    }

    // core matching loop — shared by all order types
    private static Trade.FillState snapshot(OrderBookEntry e) {
        return new Trade.FillState(e.orderId, e.clientId, e.side,
                e.getCumQty(), e.getRemainingQty(), e.getAvgPx());
    }

    private void matchAgainstBook(Order order, OrderBookEntry taker, OrderBook book, List<Trade> trades) {
        try {
            matchLoop(taker, book, trades);
        } finally {
            // keep the Order (used for reporting) in sync with what actually filled
            order.setRemainingQty(taker.getRemainingQty());
        }
    }

    private void matchLoop(OrderBookEntry taker, OrderBook book, List<Trade> trades) {
        boolean isBuy = taker.side == OrderSide.BUY;
        while (!taker.isFilled()) {
            PriceLevel bestLevel = isBuy ? book.getBestAsk() : book.getBestBid();

            if (bestLevel == null) break;

            // price check — for MARKET orders taker.price is null, always matches
            if (taker.price != null) {
                boolean priceMatches = isBuy
                        ? taker.price.compareTo(bestLevel.price) >= 0
                        : taker.price.compareTo(bestLevel.price) <= 0;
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
                    snapshot(taker),
                    snapshot(maker)
            ));

            // if maker fully filled, remove from book
            if (maker.isFilled()) {
                book.removeFilledHead(bestLevel);
            }
        }
    }

    // FOK pre-check — walks the book without modifying it
    private boolean canFullyFill(Order order, OrderBook book) {
        boolean isBuy = order.getSide() == OrderSide.BUY;
        BigDecimal remaining = order.getQuantity();

        List<PriceLevel> levels = isBuy ? book.getAskLevels() : book.getBidLevels();

        for (PriceLevel level : levels) {
            // price boundary check for limit FOK (type is FOK here, so key off the price;
            // a null price means a market FOK with no price boundary)
            if (order.getPrice() != null) {
                boolean priceOk = isBuy
                        ? order.getPrice().compareTo(level.price) >= 0
                        : order.getPrice().compareTo(level.price) <= 0;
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