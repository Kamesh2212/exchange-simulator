package tradeexchange.simulator.engine;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Thread-safe hand-off from the FIX and Kafka threads to the simulation thread, which
 * drains it at the start of every tick. Keeps all agent state single-threaded.
 */
@Component
public class EventInbox {

    private final ConcurrentLinkedQueue<SimEvent> queue = new ConcurrentLinkedQueue<>();

    public void post(SimEvent event) {
        queue.add(event);
    }

    public List<SimEvent> drain() {
        List<SimEvent> out = new ArrayList<>();
        SimEvent e;
        while ((e = queue.poll()) != null) out.add(e);
        return out;
    }
}
