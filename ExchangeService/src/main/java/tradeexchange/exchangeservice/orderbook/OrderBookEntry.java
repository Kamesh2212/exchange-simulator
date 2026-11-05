package tradeexchange.exchangeservice.orderbook;

import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Order;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class OrderBookEntry {

    private static final int PX_SCALE = 8;

    public final String orderId;
    public final String clientId;
    public final BigDecimal price;
    public final OrderSide side;
    public final long sequenceNumber;
    private BigDecimal remainingQty;

    // cumulative execution state across every fill this order has received,
    // so execution reports can carry correct CumQty / AvgPx even for resting orders
    private BigDecimal cumQty = BigDecimal.ZERO;
    private BigDecimal filledNotional = BigDecimal.ZERO;

    public OrderBookEntry(Order order) {
        this.orderId = order.getOrderId();
        this.clientId = order.getClientId();
        this.price = order.getPrice();
        this.side = order.getSide();
        this.sequenceNumber = order.getSequenceNumber();
        this.remainingQty = order.getRemainingQty();
    }

    public void fill(BigDecimal qty, BigDecimal executionPrice) {
        if (qty.compareTo(remainingQty) > 0) {
            throw new IllegalArgumentException(
                    "Fill quantity " + qty + " exceeds remaining " + remainingQty
            );
        }
        remainingQty = remainingQty.subtract(qty);
        cumQty = cumQty.add(qty);
        filledNotional = filledNotional.add(qty.multiply(executionPrice));
    }

    public BigDecimal getRemainingQty() {
        return remainingQty;
    }

    public BigDecimal getCumQty() {
        return cumQty;
    }

    // volume-weighted average execution price; zero if nothing has filled yet
    public BigDecimal getAvgPx() {
        if (cumQty.signum() == 0) return BigDecimal.ZERO;
        return filledNotional.divide(cumQty, PX_SCALE, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    public boolean isFilled() {
        return remainingQty.compareTo(BigDecimal.ZERO) == 0;
    }
}
