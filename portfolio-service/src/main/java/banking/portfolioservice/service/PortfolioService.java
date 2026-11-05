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
    PortfolioResponse reserveCash(UUID userId, CashRequest request, String idempotencyKey);
    PortfolioResponse releaseCash(UUID userId, CashRequest request, String idempotencyKey);
    PortfolioResponse reserveShares(UUID userId, banking.portfolioservice.dto.request.SharesRequest request, String idempotencyKey);
    PortfolioResponse releaseShares(UUID userId, banking.portfolioservice.dto.request.SharesRequest request, String idempotencyKey);
    PortfolioResponse applyFill(UUID userId, banking.portfolioservice.dto.request.FillRequest request, String idempotencyKey);
    void removePosition(UUID userId, String symbol, int quantity);
}