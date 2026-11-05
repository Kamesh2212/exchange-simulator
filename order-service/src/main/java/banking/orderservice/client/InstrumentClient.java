// client/InstrumentClient.java
package banking.orderservice.client;

import banking.orderservice.dto.external.InstrumentResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(name = "instrument-service")
public interface InstrumentClient {

    @GetMapping("/api/instruments/{id}")
    InstrumentResponse getInstrument(@PathVariable UUID id);
}