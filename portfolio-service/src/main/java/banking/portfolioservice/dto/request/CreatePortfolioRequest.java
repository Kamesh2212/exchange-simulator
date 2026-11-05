// request/CreatePortfolioRequest.java
package banking.portfolioservice.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class CreatePortfolioRequest {

    @NotNull(message = "User ID is required")
    private UUID userId;

    private String currency = "GBP";
}