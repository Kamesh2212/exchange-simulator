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

        boolean needsPrice = request.getType() == OrderType.LIMIT || request.getType() == OrderType.STOP_LIMIT;
        if (needsPrice && request.getPrice() == null)
            return ValidationResult.reject(request.getType() + " order requires a price");

        if (needsPrice && request.getPrice().compareTo(BigDecimal.ZERO) <= 0)
            return ValidationResult.reject("Price must be positive");

        boolean needsStop = request.getType() == OrderType.STOP || request.getType() == OrderType.STOP_LIMIT;
        if (needsStop && (request.getStopPrice() == null || request.getStopPrice().signum() <= 0))
            return ValidationResult.reject(request.getType() + " order requires a stop price (StopPx) greater than zero");

        if (request.getInstrumentId() == null || request.getInstrumentId().isBlank())
            return ValidationResult.reject("Instrument ID required");

        return ValidationResult.accept();
    }
}