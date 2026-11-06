package tradeexchange.simulator.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tradeexchange.simulator.engine.EventInbox;
import tradeexchange.simulator.engine.SimEvent;
import tradeexchange.simulator.market.MarketView;

import java.util.ArrayList;
import java.util.List;

/**
 * Public market data every participant can see: the exchange's order-book snapshots
 * ({@code book.depth}) and trade prints ({@code trades.executed}), including trades by
 * real users. Messages are JSON without type headers, so they are parsed here.
 */
@Slf4j
@Component
public class MarketDataListener {

    private final EventInbox inbox;
    private final ObjectMapper mapper;

    public MarketDataListener(EventInbox inbox, ObjectMapper mapper) {
        this.inbox = inbox;
        this.mapper = mapper;
    }

    @KafkaListener(topics = "book.depth")
    public void onDepth(String json) {
        try {
            JsonNode n = mapper.readTree(json);
            inbox.post(new SimEvent.Depth(n.path("instrumentId").asText(),
                    levels(n.path("bids")), levels(n.path("asks")), n.path("phase").asText("CONTINUOUS")));
        } catch (Exception e) {
            log.warn("Bad depth message: {}", e.getMessage());
        }
    }

    @KafkaListener(topics = "trades.executed")
    public void onTrade(String json) {
        try {
            JsonNode n = mapper.readTree(json);
            String aggressor = n.path("aggressorSide").asText("");
            int sign = "BUY".equals(aggressor) ? 1 : "SELL".equals(aggressor) ? -1 : 0;
            inbox.post(new SimEvent.TradePrint(n.path("instrumentId").asText(),
                    n.path("executionPrice").asDouble(), n.path("quantity").asDouble(), sign));
        } catch (Exception e) {
            log.warn("Bad trade message: {}", e.getMessage());
        }
    }

    private static List<MarketView.Level> levels(JsonNode array) {
        List<MarketView.Level> out = new ArrayList<>();
        for (JsonNode l : array) {
            out.add(new MarketView.Level(l.path("price").asDouble(), l.path("quantity").asDouble()));
        }
        return out;
    }
}
