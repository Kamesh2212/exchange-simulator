package tradeexchange.exchangeservice.pipeline;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

@Configuration
public class DisruptorConfig {

    @Value("${exchange.disruptor.ring-buffer-size:65536}")
    private int ringBufferSize;  // must be power of 2

    /**
     * How the matching thread waits for the next order:
     *   blocking  — sleeps until signalled; ~0 CPU when idle, sub-millisecond wake-up (default)
     *   yielding  — spins then yields; lower latency, keeps a core fairly busy
     *   busy-spin — never sleeps; lowest latency, pins a whole CPU core at 100% even when idle
     */
    @Value("${exchange.disruptor.wait-strategy:blocking}")
    private String waitStrategy;

    @Bean
    public Disruptor<OrderEvent> disruptor(OrderEventHandler handler) {
        ThreadFactory threadFactory = Executors.defaultThreadFactory();

        Disruptor<OrderEvent> disruptor = new Disruptor<>(
            new OrderEventFactory(),
            ringBufferSize,
            threadFactory,
            ProducerType.MULTI,        // multiple threads can publish (gateway threads)
            waitStrategy(waitStrategy)
        );

        disruptor.handleEventsWith(handler);
        disruptor.start();
        return disruptor;
    }

    static WaitStrategy waitStrategy(String name) {
        return switch (name == null ? "" : name.trim().toLowerCase()) {
            case "busy-spin", "busyspin" -> new BusySpinWaitStrategy();
            case "yielding" -> new YieldingWaitStrategy();
            case "blocking", "" -> new BlockingWaitStrategy();
            default -> throw new IllegalArgumentException(
                    "exchange.disruptor.wait-strategy must be blocking, yielding or busy-spin, not '" + name + "'");
        };
    }

    @Bean
    public RingBuffer<OrderEvent> ringBuffer(Disruptor<OrderEvent> disruptor) {
        return disruptor.getRingBuffer();
    }
}
