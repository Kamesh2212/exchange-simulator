package tradeexchange.exchangeservice.fix.gateway;

import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.gateway.OrderRequest;
import tradeexchange.exchangeservice.domain.Enum.OrderType;

import java.math.BigDecimal;

@Component
public class OrderValidator {

    public ValidationResult validate(OrderRequest request) {
        if (request.getQuantity() == null || request.getQuantity().compareTo(BigDecimal.ZERO) <= 0)
            return ValidationResult.reject("Quantity must be positive");

        if (request.getType() == OrderType.LIMIT && request.getPrice() == null)
            return ValidationResult.reject("LIMIT order requires a price");

        if (request.getType() == OrderType.LIMIT && request.getPrice().compareTo(BigDecimal.ZERO) <= 0)
            return ValidationResult.reject("Price must be positive");

        if (request.getInstrumentId() == null || request.getInstrumentId().isBlank())
            return ValidationResult.reject("Instrument ID required");

        return ValidationResult.accept();
    }
}