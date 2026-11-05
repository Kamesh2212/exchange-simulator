package banking.marketdataservice.client;

import banking.marketdataservice.client.dto.InstrumentResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class InstrumentClient {


    private final RestTemplate restTemplate;

    @Value("${instrument.service.url:http://instrument-service}")
    private String baseUrl;

    public List<InstrumentResponse> getAllActive() {
        try {
            var response = restTemplate.exchange(
                    baseUrl + "/api/instruments?active=true",
                    HttpMethod.GET,
                    null,
                    new ParameterizedTypeReference<PageResponse<InstrumentResponse>>() {}
            );
            // InstrumentService returns a Spring Page ({"content": [...], ...}), not a bare list
            PageResponse<InstrumentResponse> page = response.getBody();
            return page != null && page.content() != null ? page.content() : Collections.emptyList();
        } catch (Exception e) {
            log.error("Failed to load instruments from InstrumentService: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record PageResponse<T>(List<T> content) {}
}
