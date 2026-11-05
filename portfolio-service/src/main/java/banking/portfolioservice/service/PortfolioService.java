package banking.portfolioservice.service;

import banking.portfolioservice.dto.request.CashRequest;
import banking.portfolioservice.dto.request.CreatePortfolioRequest;
import banking.portfolioservice.dto.request.UpdatePositionRequest;
import banking.portfolioservice.dto.response.PortfolioResponse;

import java.util.UUID;

public interface PortfolioService {
    PortfolioResponse createPortfolio(CreatePortfolioRequest request);
    PortfolioResponse  getPortfolio(UUID userId);
    PortfolioResponse deposit(UUID userId, CashRequest request);
    PortfolioResponse withdraw(UUID userId, CashRequest request);
    PortfolioResponse updatePosition(UUID userId, UpdatePositionRequest request);
    void removePosition(UUID userId, String symbol, int quantity);
}