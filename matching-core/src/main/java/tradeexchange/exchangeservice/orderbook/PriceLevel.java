package tradeexchange.exchangeservice.orderbook;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Iterator;

public class PriceLevel {

    public final BigDecimal price;
    private final ArrayDeque<OrderBookEntry> orders;
    private BigDecimal totalQuantity;

    public PriceLevel(BigDecimal price) {
        this.price = price;
        this.orders = new ArrayDeque<>();
        this.totalQuantity = BigDecimal.ZERO;
    }

    // add an order to the back of the queue
    public void addOrder(OrderBookEntry entry) {
        orders.offer(entry);
        totalQuantity = totalQuantity.add(entry.getRemainingQty());
    }

    // remove a specific order by orderId (for cancels)
    public void removeOrder(String orderId) {
        Iterator<OrderBookEntry> iterator = orders.iterator();
        while (iterator.hasNext()) {
            OrderBookEntry entry = iterator.next();
            if (entry.orderId.equals(orderId)) {
                totalQuantity = totalQuantity.subtract(entry.getRemainingQty());
                iterator.remove();
                break;
            }
        }
    }

    // called by matching engine after a partial fill to keep totalQuantity in sync
    public void reduceTotal(BigDecimal qty) {
        totalQuantity = totalQuantity.subtract(qty);
    }

    // look at the first order without removing it
    public OrderBookEntry peek() {
        return orders.peek();
    }

    // remove and return the first order
    public OrderBookEntry poll() {
        OrderBookEntry entry = orders.pollFirst();
        if (entry != null) {
            totalQuantity = totalQuantity.subtract(entry.getRemainingQty());
        }
        return entry;
    }

    // is there anything left at this price level?
    public boolean isEmpty() {
        return orders.isEmpty();
    }

    public int getOrderCount() {
        return orders.size();
    }

    public BigDecimal getTotalQuantity() {
        return totalQuantity;
    }
}