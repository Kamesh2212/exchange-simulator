package banking.portfolioservice.service.impl;

import banking.portfolioservice.client.MarketDataClient;
import banking.portfolioservice.dto.request.CashRequest;
import banking.portfolioservice.dto.request.CreatePortfolioRequest;
import banking.portfolioservice.dto.request.UpdatePositionRequest;
import banking.portfolioservice.dto.response.PortfolioResponse;
import banking.portfolioservice.dto.response.PositionResponse;
import banking.portfolioservice.dto.response.PriceResponse;
import banking.portfolioservice.entity.Portfolio;
import banking.portfolioservice.entity.Position;
import banking.portfolioservice.exception.DuplicateResourceException;
import banking.portfolioservice.exception.InsufficientFundsException;
import banking.portfolioservice.exception.ResourceNotFoundException;
import banking.portfolioservice.repository.PortfolioRepository;
import banking.portfolioservice.repository.PositionRepository;
import banking.portfolioservice.service.PortfolioService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioServiceImpl implements PortfolioService {

    private final PortfolioRepository portfolioRepository;
    private final PositionRepository positionRepository;
    private final MarketDataClient marketDataClient;

    @Override
    @Transactional
    public PortfolioResponse createPortfolio(CreatePortfolioRequest request) {
        if (portfolioRepository.existsByUserId(request.getUserId())) {
            throw new DuplicateResourceException(
                "Portfolio already exists for user: " + request.getUserId()
            );
        }

        Portfolio portfolio = Portfolio.builder()
                .userId(request.getUserId())
                .currency(request.getCurrency() != null ? request.getCurrency() : "GBP")
                .cashBalance(BigDecimal.ZERO)
                .build();

        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    public PortfolioResponse getPortfolio(UUID userId) {
        Portfolio portfolio = findByUserId(userId);
        return toResponse(portfolio);
    }

    @Override
    @Transactional
    public PortfolioResponse deposit(UUID userId, CashRequest request) {
        Portfolio portfolio = findByUserId(userId);
        portfolio.setCashBalance(portfolio.getCashBalance().add(request.getAmount()));
        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    @Transactional
    public PortfolioResponse withdraw(UUID userId, CashRequest request) {
        Portfolio portfolio = findByUserId(userId);

        if (portfolio.getCashBalance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientFundsException(
                "Insufficient cash balance. Available: " + portfolio.getCashBalance()
            );
        }

        portfolio.setCashBalance(portfolio.getCashBalance().subtract(request.getAmount()));
        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    @Transactional
    public PortfolioResponse updatePosition(UUID userId, UpdatePositionRequest request) {
        Portfolio portfolio = findByUserId(userId);

        Position position = positionRepository
                .findByPortfolioIdAndSymbol(portfolio.getId(), request.getSymbol())
                .orElse(null);

        if (position == null) {
            // new position
            position = Position.builder()
                    .portfolio(portfolio)
                    .instrumentId(request.getInstrumentId())
                    .symbol(request.getSymbol())
                    .quantity(request.getQuantity())
                    .averageCost(request.getPrice())
                    .build();
        } else {
            // existing position — recalculate average cost
            BigDecimal existingValue = position.getAverageCost()
                    .multiply(position.getQuantity());
            BigDecimal newValue = request.getPrice()
                    .multiply(request.getQuantity());
            BigDecimal totalQuantity = position.getQuantity()
                    .add(request.getQuantity());
            BigDecimal newAverageCost = existingValue.add(newValue)
                    .divide(totalQuantity, 4, RoundingMode.HALF_UP);

            position.setQuantity(totalQuantity);
            position.setAverageCost(newAverageCost);
        }

        positionRepository.save(position);
        return toResponse(portfolioRepository.findById(portfolio.getId()).orElseThrow());
    }

    @Override
    @Transactional
    public void removePosition(UUID userId, String symbol, int quantity) {
        Portfolio portfolio = findByUserId(userId);

        Position position = positionRepository
                .findByPortfolioIdAndSymbol(portfolio.getId(), symbol)
                .orElseThrow(() -> new ResourceNotFoundException(
                    "Position not found for symbol: " + symbol
                ));

        BigDecimal newQuantity = position.getQuantity()
                .subtract(BigDecimal.valueOf(quantity));

        if (newQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new InsufficientFundsException(
                "Insufficient quantity. Available: " + position.getQuantity()
            );
        }

        if (newQuantity.compareTo(BigDecimal.ZERO) == 0) {
            positionRepository.delete(position);
        } else {
            position.setQuantity(newQuantity);
            positionRepository.save(position);
        }
    }

    // --- helpers ---

    private Portfolio findByUserId(UUID userId) {
        return portfolioRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    "Portfolio not found for user: " + userId
                ));
    }

    private PortfolioResponse toResponse(Portfolio portfolio) {
        List<Position> positions = positionRepository
                .findByPortfolioId(portfolio.getId());

        List<PositionResponse> positionResponses = positions.stream()
                .map(this::toPositionResponse)
                .toList();

        BigDecimal totalMarketValue = positionResponses.stream()
                .map(PositionResponse::getMarketValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalPnl = positionResponses.stream()
                .map(PositionResponse::getUnrealizedPnl)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return PortfolioResponse.builder()
                .id(portfolio.getId())
                .userId(portfolio.getUserId())
                .cashBalance(portfolio.getCashBalance())
                .currency(portfolio.getCurrency())
                .totalMarketValue(totalMarketValue)
                .totalUnrealizedPnl(totalPnl)
                .totalPortfolioValue(portfolio.getCashBalance().add(totalMarketValue))
                .positions(positionResponses)
                .createdAt(portfolio.getCreatedAt())
                .build();
    }

    private PositionResponse toPositionResponse(Position position) {
        BigDecimal currentPrice;

        try {
            PriceResponse priceResponse = marketDataClient.getPrice(position.getSymbol());
            currentPrice = priceResponse.getPrice();
        } catch (Exception e) {
            log.warn("Could not fetch price for {}, using average cost", position.getSymbol());
            currentPrice = position.getAverageCost();
        }

        BigDecimal marketValue = currentPrice.multiply(position.getQuantity())
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal costBasis = position.getAverageCost().multiply(position.getQuantity())
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal unrealizedPnl = marketValue.subtract(costBasis)
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal unrealizedPnlPercent = costBasis.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : unrealizedPnl.divide(costBasis, 4, RoundingMode.HALF_UP)
                        .multiply(new BigDecimal("100"));

        return PositionResponse.builder()
                .id(position.getId())
                .instrumentId(position.getInstrumentId())
                .symbol(position.getSymbol())
                .quantity(position.getQuantity())
                .averageCost(position.getAverageCost())
                .currentPrice(currentPrice)
                .marketValue(marketValue)
                .unrealizedPnl(unrealizedPnl)
                .unrealizedPnlPercent(unrealizedPnlPercent)
                .createdAt(position.getCreatedAt())
                .build();
    }
}