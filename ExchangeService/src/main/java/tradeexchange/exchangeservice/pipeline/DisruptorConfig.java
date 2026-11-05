package tradeexchange.exchangeservice.pipeline;

import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.RingBuffer;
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

    @Bean
    public Disruptor<OrderEvent> disruptor(OrderEventHandler handler) {
        ThreadFactory threadFactory = Executors.defaultThreadFactory();

        Disruptor<OrderEvent> disruptor = new Disruptor<>(
            new OrderEventFactory(),
            ringBufferSize,
            threadFactory,
            ProducerType.MULTI,        // multiple threads can publish (gateway threads)
            new BusySpinWaitStrategy() // lowest latency — burns CPU, worth it here
        );

        disruptor.handleEventsWith(handler);
        disruptor.start();
        return disruptor;
    }

    @Bean
    public RingBuffer<OrderEvent> ringBuffer(Disruptor<OrderEvent> disruptor) {
        return disruptor.getRingBuffer();
    }
}