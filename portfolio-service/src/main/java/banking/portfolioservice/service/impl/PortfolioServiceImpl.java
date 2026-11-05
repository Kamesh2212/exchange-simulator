package banking.portfolioservice.service.impl;

import banking.portfolioservice.client.MarketDataClient;
import banking.portfolioservice.dto.request.CashRequest;
import banking.portfolioservice.dto.request.CreatePortfolioRequest;
import banking.portfolioservice.dto.request.FillRequest;
import banking.portfolioservice.dto.request.SharesRequest;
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

/**
 * Cash, positions and P&L for each user.
 *
 * Balances are split into total and reserved: open BUY orders reserve cash and open SELL
 * orders reserve shares, so a user can never commit the same money (or shares) twice.
 * Every mutation takes a row lock on the portfolio (SELECT ... FOR UPDATE) first.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioServiceImpl implements PortfolioService {

    private static final int SCALE = 4;

    private final PortfolioRepository portfolioRepository;
    private final PositionRepository positionRepository;
    private final MarketDataClient marketDataClient;
    private final banking.portfolioservice.repository.ProcessedOperationRepository processedOperations;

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
        return toResponse(findByUserId(userId));
    }

    @Override
    @Transactional
    public PortfolioResponse deposit(UUID userId, CashRequest request) {
        Portfolio portfolio = lock(userId);
        portfolio.setCashBalance(portfolio.getCashBalance().add(request.getAmount()));
        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    @Transactional
    public PortfolioResponse withdraw(UUID userId, CashRequest request) {
        Portfolio portfolio = lock(userId);
        BigDecimal available = availableCash(portfolio);

        if (available.compareTo(request.getAmount()) < 0) {
            throw new InsufficientFundsException(
                "Insufficient available cash. Available: " + available
                    + " (reserved for open orders: " + portfolio.getReservedCash() + ")"
            );
        }

        portfolio.setCashBalance(portfolio.getCashBalance().subtract(request.getAmount()));
        return toResponse(portfolioRepository.save(portfolio));
    }

    // ---------- reservations (called by order-service) ----------

    @Override
    @Transactional
    public PortfolioResponse reserveCash(UUID userId, CashRequest request, String idempotencyKey) {
        Portfolio portfolio = lock(userId);
        if (alreadyApplied(idempotencyKey)) return toResponse(portfolio);
        BigDecimal available = availableCash(portfolio);

        if (available.compareTo(request.getAmount()) < 0) {
            throw new InsufficientFundsException(
                "Insufficient available cash. Required: " + request.getAmount() + ", available: " + available
            );
        }
        portfolio.setReservedCash(portfolio.getReservedCash().add(request.getAmount()));
        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    @Transactional
    public PortfolioResponse releaseCash(UUID userId, CashRequest request, String idempotencyKey) {
        Portfolio portfolio = lock(userId);
        if (alreadyApplied(idempotencyKey)) return toResponse(portfolio);
        portfolio.setReservedCash(clampAtZero(portfolio.getReservedCash().subtract(request.getAmount()),
                "reservedCash", userId));
        return toResponse(portfolioRepository.save(portfolio));
    }

    @Override
    @Transactional
    public PortfolioResponse reserveShares(UUID userId, SharesRequest request, String idempotencyKey) {
        Portfolio portfolio = lock(userId);
        if (alreadyApplied(idempotencyKey)) return toResponse(portfolio);
        Position position = positionRepository
                .findByPortfolioIdAndSymbol(portfolio.getId(), request.getSymbol())
                .orElseThrow(() -> new InsufficientFundsException(
                        "No position in " + request.getSymbol() + " to sell (short selling is not supported)"));

        BigDecimal available = position.getQuantity().subtract(position.getReservedQuantity());
        if (available.compareTo(request.getQuantity()) < 0) {
            throw new InsufficientFundsException(
                "Insufficient available shares of " + request.getSymbol()
                    + ". Required: " + request.getQuantity() + ", available: " + available);
        }
        position.setReservedQuantity(position.getReservedQuantity().add(request.getQuantity()));
        positionRepository.save(position);
        return toResponse(portfolio);
    }

    @Override
    @Transactional
    public PortfolioResponse releaseShares(UUID userId, SharesRequest request, String idempotencyKey) {
        Portfolio portfolio = lock(userId);
        if (alreadyApplied(idempotencyKey)) return toResponse(portfolio);
        positionRepository.findByPortfolioIdAndSymbol(portfolio.getId(), request.getSymbol())
                .ifPresent(position -> {
                    position.setReservedQuantity(clampAtZero(
                            position.getReservedQuantity().subtract(request.getQuantity()),
                            "reservedQuantity", userId));
                    positionRepository.save(position);
                    deleteIfEmpty(position);
                });
        return toResponse(portfolio);
    }

    // ---------- fill settlement (called by order-service for every execution) ----------

    @Override
    @Transactional
    public PortfolioResponse applyFill(UUID userId, FillRequest fill, String idempotencyKey) {
        Portfolio portfolio = lock(userId);
        if (alreadyApplied(idempotencyKey)) return toResponse(portfolio);
        BigDecimal notional = fill.getQuantity().multiply(fill.getPrice()).setScale(SCALE, RoundingMode.HALF_UP);

        if (fill.getSide() == FillRequest.Side.BUY) {
            BigDecimal release = fill.getReleaseReservedCash() != null ? fill.getReleaseReservedCash() : notional;
            portfolio.setReservedCash(clampAtZero(portfolio.getReservedCash().subtract(release), "reservedCash", userId));
            portfolio.setCashBalance(portfolio.getCashBalance().subtract(notional));
            addToPosition(portfolio, fill.getInstrumentId(), fill.getSymbol(), fill.getQuantity(), fill.getPrice());
        } else {
            Position position = positionRepository
                    .findByPortfolioIdAndSymbol(portfolio.getId(), fill.getSymbol())
                    .orElseThrow(() -> new InsufficientFundsException(
                            "SELL fill for " + fill.getSymbol() + " but no position exists"));

            BigDecimal newQuantity = position.getQuantity().subtract(fill.getQuantity());
            if (newQuantity.signum() < 0) {
                // should be impossible with reservations in place — refuse rather than go short
                throw new InsufficientFundsException("SELL fill exceeds position in " + fill.getSymbol());
            }

            BigDecimal pnl = fill.getPrice().subtract(position.getAverageCost())
                    .multiply(fill.getQuantity()).setScale(SCALE, RoundingMode.HALF_UP);

            position.setQuantity(newQuantity);
            position.setReservedQuantity(clampAtZero(
                    position.getReservedQuantity().subtract(fill.getQuantity()), "reservedQuantity", userId));
            positionRepository.save(position);
            deleteIfEmpty(position);

            portfolio.setCashBalance(portfolio.getCashBalance().add(notional));
            portfolio.setRealizedPnl(portfolio.getRealizedPnl().add(pnl));
        }

        // exchange fee: real money out, so it reduces cash and realized P&L on both sides
        BigDecimal fee = fill.getFee() == null ? BigDecimal.ZERO : fill.getFee().setScale(SCALE, RoundingMode.HALF_UP);
        if (fee.signum() > 0) {
            portfolio.setCashBalance(portfolio.getCashBalance().subtract(fee));
            portfolio.setRealizedPnl(portfolio.getRealizedPnl().subtract(fee));
            portfolio.setFeesPaid(portfolio.getFeesPaid().add(fee));
        }

        return toResponse(portfolioRepository.save(portfolio));
    }

    /**
     * Seeds or adjusts a position directly (admin / test setup). Positive quantity adds at
     * {@code price}; negative quantity removes shares without changing the average cost.
     */
    @Override
    @Transactional
    public PortfolioResponse updatePosition(UUID userId, UpdatePositionRequest request) {
        Portfolio portfolio = lock(userId);

        if (request.getQuantity().signum() >= 0) {
            addToPosition(portfolio, request.getInstrumentId(), request.getSymbol(),
                    request.getQuantity(), request.getPrice());
        } else {
            Position position = positionRepository
                    .findByPortfolioIdAndSymbol(portfolio.getId(), request.getSymbol())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Position not found for symbol: " + request.getSymbol()));
            BigDecimal newQty = position.getQuantity().add(request.getQuantity());
            if (newQty.compareTo(position.getReservedQuantity()) < 0) {
                throw new InsufficientFundsException(
                        "Cannot reduce position below shares reserved for open orders");
            }
            position.setQuantity(newQty);
            positionRepository.save(position);
            deleteIfEmpty(position);
        }
        return toResponse(portfolio);
    }

    @Override
    @Transactional
    public void removePosition(UUID userId, String symbol, int quantity) {
        UpdatePositionRequest req = new UpdatePositionRequest();
        req.setSymbol(symbol);
        req.setQuantity(BigDecimal.valueOf(quantity).negate());
        updatePosition(userId, req);
    }

    // --- helpers ---

    /**
     * True if this key was applied before (the caller is retrying). Otherwise records it in the
     * current transaction, so it commits — or rolls back — together with the change itself.
     */
    private boolean alreadyApplied(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) return false;
        if (processedOperations.existsById(idempotencyKey)) {
            log.info("Idempotency-Key {} already applied — ignoring repeat", idempotencyKey);
            return true;
        }
        processedOperations.save(new banking.portfolioservice.entity.ProcessedOperation(idempotencyKey));
        return false;
    }

    private void addToPosition(Portfolio portfolio, UUID instrumentId, String symbol,
                               BigDecimal quantity, BigDecimal price) {
        Position position = positionRepository
                .findByPortfolioIdAndSymbol(portfolio.getId(), symbol)
                .orElse(null);

        if (position == null) {
            position = Position.builder()
                    .portfolio(portfolio)
                    .instrumentId(instrumentId)
                    .symbol(symbol)
                    .quantity(quantity)
                    .averageCost(price)
                    .build();
        } else {
            BigDecimal totalQuantity = position.getQuantity().add(quantity);
            if (totalQuantity.signum() > 0) {
                BigDecimal totalCost = position.getAverageCost().multiply(position.getQuantity())
                        .add(price.multiply(quantity));
                position.setAverageCost(totalCost.divide(totalQuantity, SCALE, RoundingMode.HALF_UP));
            }
            position.setQuantity(totalQuantity);
        }
        positionRepository.save(position);
    }

    private void deleteIfEmpty(Position position) {
        if (position.getQuantity().signum() == 0 && position.getReservedQuantity().signum() == 0) {
            positionRepository.delete(position);
        }
    }

    private static BigDecimal availableCash(Portfolio p) {
        return p.getCashBalance().subtract(p.getReservedCash());
    }

    // Releases may arrive slightly larger than what's left (rounding on per-unit reservations);
    // never let a reservation go negative.
    private static BigDecimal clampAtZero(BigDecimal value, String field, UUID userId) {
        if (value.signum() < 0) {
            if (value.abs().compareTo(new BigDecimal("0.01")) > 0) {
                log.warn("{} for user {} would go negative ({}); clamping to 0", field, userId, value);
            }
            return BigDecimal.ZERO;
        }
        return value;
    }

    private Portfolio lock(UUID userId) {
        return portfolioRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    "Portfolio not found for user: " + userId
                ));
    }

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
                .reservedCash(portfolio.getReservedCash())
                .availableCash(availableCash(portfolio))
                .realizedPnl(portfolio.getRealizedPnl())
                .feesPaid(portfolio.getFeesPaid())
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
                .setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal costBasis = position.getAverageCost().multiply(position.getQuantity())
                .setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal unrealizedPnl = marketValue.subtract(costBasis)
                .setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal unrealizedPnlPercent = costBasis.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : unrealizedPnl.divide(costBasis, SCALE, RoundingMode.HALF_UP)
                        .multiply(new BigDecimal("100"));

        return PositionResponse.builder()
                .id(position.getId())
                .instrumentId(position.getInstrumentId())
                .symbol(position.getSymbol())
                .quantity(position.getQuantity())
                .reservedQuantity(position.getReservedQuantity())
                .availableQuantity(position.getQuantity().subtract(position.getReservedQuantity()))
                .averageCost(position.getAverageCost())
                .currentPrice(currentPrice)
                .marketValue(marketValue)
                .unrealizedPnl(unrealizedPnl)
                .unrealizedPnlPercent(unrealizedPnlPercent)
                .createdAt(position.getCreatedAt())
                .build();
    }
}
