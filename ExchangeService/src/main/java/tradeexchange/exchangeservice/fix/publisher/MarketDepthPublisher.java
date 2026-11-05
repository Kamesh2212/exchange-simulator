package tradeexchange.exchangeservice.fix.publisher;

import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.PriceLevel;

@Component
public class MarketDepthPublisher {

    // publishes top of book snapshot after every match
    // your MarketDataService can consume this to show live bid/ask
    public void publish(OrderBook book) {
        PriceLevel bestBid = book.getBestBid();
        PriceLevel bestAsk = book.getBestAsk();

        System.out.printf(
            "DEPTH | instrument=%s | bestBid=%s (%s) | bestAsk=%s (%s)%n",
            book.getInstrumentId(),
            bestBid != null ? bestBid.price : "NONE",
            bestBid != null ? bestBid.getTotalQuantity() : 0,
            bestAsk != null ? bestAsk.price : "NONE",
            bestAsk != null ? bestAsk.getTotalQuantity() : 0
        );
    }
}