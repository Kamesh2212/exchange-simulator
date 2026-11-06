package tradeexchange.exchangeservice.pipeline;

import com.lmax.disruptor.EventHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import quickfix.SessionID;
import tradeexchange.exchangeservice.matching.AuctionResult;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.domain.Enum.EventType;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.persistence.OrderAuditHandler;
import tradeexchange.exchangeservice.persistence.TradePersistenceHandler;
import tradeexchange.exchangeservice.fix.publisher.MarketDepthPublisher;
import tradeexchange.exchangeservice.fix.publisher.OrderStatusPublisher;
import tradeexchange.exchangeservice.kafka.TradePublisher;

import java.util.HashMap;
import java.util.Map;

/**
 * The single matching thread: every order event passes through here in sequence.
 *
 * Several brokers can be connected (order-service, market-simulator), so the handler
 * remembers which FIX session each working order came from and sends each side of a
 * trade its report on its own session. Only touched from this thread, so a plain map.
 */
@Slf4j
@Component
public class OrderEventHandler implements EventHandler<OrderEvent> {

    private final MatchingEngine matchingEngine;
    private final OrderStatusPublisher orderStatusPublisher;
    private final TradePublisher tradePublisher;
    private final MarketDepthPublisher marketDepthPublisher;
    private final TradePersistenceHandler tradePersistenceHandler;
    private final OrderAuditHandler orderAuditHandler;

    // working orders -> the broker session that owns them (and their instrument, for cancel-on-disconnect)
    private record Owner(SessionID session, String instrumentId) {}
    private final Map<String, Owner> orderSessions = new HashMap<>();

    public OrderEventHandler(MatchingEngine matchingEngine,
                             OrderStatusPublisher orderStatusPublisher,
                             TradePublisher tradePublisher,
                             MarketDepthPublisher marketDepthPublisher,
                             TradePersistenceHandler tradePersistenceHandler,
                             OrderAuditHandler orderAuditHandler) {
        this.matchingEngine = matchingEngine;
        this.orderStatusPublisher = orderStatusPublisher;
        this.tradePublisher = tradePublisher;
        this.marketDepthPublisher = marketDepthPublisher;
        this.tradePersistenceHandler = tradePersistenceHandler;
        this.orderAuditHandler = orderAuditHandler;
    }

    @Override
    public void onEvent(OrderEvent event, long sequence, boolean endOfBatch) {
        try {
            if (event.eventType == EventType.NEW_ORDER) {
                onNewOrder(event, sequence);
            } else if (event.eventType == EventType.CANCEL_ORDER) {
                onCancel(event, sequence);
            } else if (event.eventType == EventType.SESSION_LOGOUT) {
                onSessionLogout(event.sessionId, sequence);
            } else if (event.eventType == EventType.TIMER) {
                onTimer(sequence);
            }
        } catch (Exception e) {
            log.error("[seq={}] Unhandled error in OrderEventHandler — event dropped: {}",
                    sequence, e.getMessage(), e);
        } finally {
            event.clear();
        }
    }

    private void onNewOrder(OrderEvent event, long sequence) {
        Order order = mapToOrder(event);
        orderSessions.put(order.getOrderId(), new Owner(event.sessionId, order.getInstrumentId()));

        MatchResult result = matchingEngine.process(order);
        OrderBook book = matchingEngine.getBook(order.getInstrumentId());
        boolean changed = report(result, event.sessionId, book, sequence);
        changed |= reportTriggered(result.getTriggered(), book, sequence);

        // the book changed if the order traded or now rests in it (a waiting stop is not in it)
        if (changed || (book != null && book.getEntry(order.getOrderId()) != null)) {
            publishDepth(book, sequence);
        }
    }

    /** Reports one processed order to its broker, records its trades. @return true if it traded */
    private boolean report(MatchResult result, SessionID session, OrderBook book, long sequence) {
        orderStatusPublisher.publish(result, session, this::sessionOf);
        orderAuditHandler.audit(result);
        if (result.hasTraded()) {
            tradePersistenceHandler.persist(result.getTrades());
            try {
                tradePublisher.publish(result.getTrades());
            } catch (Exception e) {
                log.error("[seq={}] Kafka publish failed — trade persisted but not streamed: {}",
                        sequence, e.getMessage());
            }
        }
        forgetFinishedOrders(result, book);
        return result.hasTraded();
    }

    /** Stop orders that fired: each is reported to the broker that placed it. @return true if any traded or now rests */
    private boolean reportTriggered(java.util.List<MatchResult> triggered, OrderBook book, long sequence) {
        boolean changed = false;
        for (MatchResult fired : triggered) {
            String id = fired.getOrder().getOrderId();
            SessionID owner = sessionOf(id);
            log.info("Stop order {} triggered: {} as {}", id, fired.getFinalStatus(), fired.getOrder().getType());
            if (owner == null) {
                log.warn("No session known for triggered stop {} — report not sent", id);
                forgetFinishedOrders(fired, book);
            } else {
                report(fired, owner, book, sequence);
            }
            changed |= fired.hasTraded() || (book != null && book.getEntry(id) != null);
        }
        return changed;
    }

    /**
     * Ends auctions whose time is up. Every order in an auction trade was resting, so each
     * side's fill report goes to the session that placed it.
     */
    private void onTimer(long sequence) {
        for (AuctionResult auction : matchingEngine.onTime(matchingEngine.now())) {
            log.info("{} auction for {} ended: {} shares at {}", auction.ended(), auction.instrumentId(),
                    auction.volume(), auction.price());
            if (auction.hasTraded()) {
                orderStatusPublisher.publishAuctionFills(auction, this::sessionOf);
                tradePersistenceHandler.persist(auction.trades());
                try {
                    tradePublisher.publish(auction.trades());
                } catch (Exception e) {
                    log.error("[seq={}] Kafka publish failed — auction trades persisted but not streamed: {}",
                            sequence, e.getMessage());
                }
                for (Trade trade : auction.trades()) {
                    if (trade.getTaker().isFullyFilled()) orderSessions.remove(trade.getTakerOrderId());
                    if (trade.getMaker().isFullyFilled()) orderSessions.remove(trade.getMakerOrderId());
                }
            }
            OrderBook book = matchingEngine.getBook(auction.instrumentId());
            reportTriggered(auction.triggered(), book, sequence);
            publishDepth(book, sequence);
        }
    }

    private void onCancel(OrderEvent event, long sequence) {
        var cancelled = matchingEngine.cancel(event.orderId, event.instrumentId);
        if (cancelled.isPresent()) {
            orderStatusPublisher.publishCancelled(cancelled.get(), event.instrumentId,
                    event.cancelRequestId, event.sessionId);
            orderSessions.remove(event.orderId);
            publishDepth(matchingEngine.getBook(event.instrumentId), sequence);
        } else {
            // not in the book: already filled, already cancelled, or unknown
            orderStatusPublisher.publishCancelReject(event.orderId, event.cancelRequestId,
                    "Order not found in book (already filled or cancelled)", event.sessionId);
        }
    }

    /**
     * Cancel-on-disconnect: a broker that drops can't manage its orders any more, so every
     * order it has resting is pulled from the book (as real exchanges do). No reports are
     * sent — the session is gone; the broker resynchronises when it reconnects.
     */
    private void onSessionLogout(SessionID session, long sequence) {
        var owned = orderSessions.entrySet().stream()
                .filter(e -> e.getValue().session().equals(session))
                .map(e -> Map.entry(e.getKey(), e.getValue().instrumentId()))
                .toList();
        java.util.Set<String> touched = new java.util.HashSet<>();
        for (var e : owned) {
            if (matchingEngine.cancel(e.getKey(), e.getValue()).isPresent()) touched.add(e.getValue());
            orderSessions.remove(e.getKey());
        }
        touched.forEach(instrument -> publishDepth(matchingEngine.getBook(instrument), sequence));
        log.info("Session {} disconnected: cancelled {} resting orders", session, owned.size());
    }

    // drop session entries for orders that are no longer working
    private void forgetFinishedOrders(MatchResult result, OrderBook book) {
        String takerId = result.getOrder().getOrderId();
        // still working if it rests in the book or is a stop waiting for its trigger
        if (book == null || (book.getEntry(takerId) == null && !book.hasStop(takerId))) {
            orderSessions.remove(takerId);
        }
        for (Trade trade : result.getTrades()) {
            if (trade.getMaker().isFullyFilled()) {
                orderSessions.remove(trade.getMakerOrderId());
            }
        }
    }

    private SessionID sessionOf(String orderId) {
        Owner owner = orderSessions.get(orderId);
        return owner == null ? null : owner.session();
    }

    private void publishDepth(OrderBook book, long sequence) {
        try {
            marketDepthPublisher.publish(book, book == null ? null : matchingEngine.indicative(book.getInstrumentId()));
        } catch (Exception e) {
            log.error("[seq={}] Market depth publish failed: {}", sequence, e.getMessage());
        }
    }

    /** Number of orders currently tracked as working (for tests / diagnostics). */
    int trackedOrderCount() {
        return orderSessions.size();
    }

    private Order mapToOrder(OrderEvent event) {
        Order order = new Order();
        order.setOrderId(event.orderId);
        order.setClientId(event.clientId);
        order.setInstrumentId(event.instrumentId);
        order.setSide(event.side);
        order.setType(event.type);
        order.setTimeInForce(event.timeInForce);
        order.setPrice(event.price);
        order.setQuantity(event.quantity);
        order.setRemainingQty(event.quantity);
        order.setStopPrice(event.stopPrice);
        return order;
    }
}
