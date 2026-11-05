package banking.marketdataservice.scheduler;

import banking.marketdataservice.client.InstrumentClient;
import banking.marketdataservice.client.dto.InstrumentResponse;
import banking.marketdataservice.service.MockPriceGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class InstrumentLoader implements ApplicationRunner {

    private final InstrumentClient instrumentClient;
    private final MockPriceGenerator mockPriceGenerator;

    @Override
    public void run(ApplicationArguments args) {
        List<InstrumentResponse> instruments = instrumentClient.getAllActive();
        if (instruments.isEmpty()) {
            log.warn("No instruments loaded from InstrumentService — using hardcoded defaults");
            return;
        }
        instruments.forEach(i -> {
            if (i.getReferencePrice() != null) {
                mockPriceGenerator.seedPrice(i.getSymbol(), i.getReferencePrice());
                log.info("Seeded {} at {}", i.getSymbol(), i.getReferencePrice());
            }
        });
        log.info("Seeded {} instruments from InstrumentService", instruments.size());
    }
}