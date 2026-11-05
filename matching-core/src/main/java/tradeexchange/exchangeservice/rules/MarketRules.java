package tradeexchange.exchangeservice.rules;

import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Order;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The trading rules of the market: fees, price/size granularity, price bands and MARKET order
 * protection. Applied by the matching engine itself, so the live exchange and backtests
 * (which both run matching-core) always follow exactly the same rules.
 *
 * @param tickSize            prices must be a whole multiple of this (null = any price)
 * @param lotSize             quantities must be a whole multiple of this (null = any quantity)
 * @param priceBand           a limit price further than this fraction from the last trade is
 *                            rejected as a likely mistake, e.g. 0.10 = ±10% (null = no band)
 * @param marketProtection    MARKET orders never fill further than this fraction beyond the
 *                            reference price when they arrive, e.g. 0.05 (null = unprotected)
 * @param makerFeeRate        fee charged to the resting order, as a fraction of the fill's value
 * @param takerFeeRate        fee charged to the incoming order, as a fraction of the fill's value
 */
public record MarketRules(BigDecimal tickSize,
                          BigDecimal lotSize,
                          BigDecimal priceBand,
                          BigDecimal marketProtection,
                          BigDecimal makerFeeRate,
                          BigDecimal takerFeeRate) {

    /** Money is held to 4 decimal places everywhere (order and portfolio databases). */
    public static final int FEE_SCALE = 4;

    /** No rules and no fees — the engine's behaviour before market rules existed. */
    public static final MarketRules NONE = new MarketRules(null, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO);

    /** The exchange's defaults: 0.01 tick, 1-share lots, ±10% band, 5% MARKET protection, 0.02% / 0.10% fees. */
    public static final MarketRules DEFAULT = new MarketRules(
            new BigDecimal("0.01"), BigDecimal.ONE, new BigDecimal("0.10"), new BigDecimal("0.05"),
            new BigDecimal("0.0002"), new BigDecimal("0.0010"));

    public MarketRules {
        makerFeeRate = makerFeeRate == null ? BigDecimal.ZERO : makerFeeRate;
        takerFeeRate = takerFeeRate == null ? BigDecimal.ZERO : takerFeeRate;
        if (makerFeeRate.signum() < 0 || takerFeeRate.signum() < 0) {
            throw new IllegalArgumentException("Fee rates cannot be negative");
        }
        requirePositive(tickSize, "tickSize");
        requirePositive(lotSize, "lotSize");
        requirePositive(priceBand, "priceBand");
        requirePositive(marketProtection, "marketProtection");
    }

    // ------------------------------------------------------------------ fees

    /** Fee for one fill of {@code quantity} at {@code price}, rounded half-up to 4 decimals. */
    public BigDecimal fee(BigDecimal quantity, BigDecimal price, boolean maker) {
        BigDecimal rate = maker ? makerFeeRate : takerFeeRate;
        if (rate.signum() == 0) return BigDecimal.ZERO.setScale(FEE_SCALE);
        return quantity.multiply(price).multiply(rate).setScale(FEE_SCALE, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ validation

    /**
     * Checks an incoming order against the rules.
     *
     * @param referencePrice the instrument's last traded price, or null if it has not traded yet
     *                       (then the price band is not applied)
     * @return the reason the order is rejected, or null if it is acceptable
     */
    public String rejectReason(Order order, BigDecimal referencePrice) {
        BigDecimal qty = order.getQuantity();
        if (qty == null || qty.signum() <= 0) {
            return "Quantity must be positive";
        }
        if (lotSize != null && !isMultiple(qty, lotSize)) {
            return "Quantity " + plain(qty) + " is not a whole number of lots (lot size " + plain(lotSize) + ")";
        }
        BigDecimal price = order.getPrice();
        if (price == null) {
            return null;   // MARKET: protected while matching instead
        }
        if (price.signum() <= 0) {
            return "Price must be positive";
        }
        if (tickSize != null && !isMultiple(price, tickSize)) {
            return "Price " + plain(price) + " is not a multiple of the tick size " + plain(tickSize);
        }
        if (priceBand != null && referencePrice != null && referencePrice.signum() > 0) {
            BigDecimal low = referencePrice.multiply(BigDecimal.ONE.subtract(priceBand));
            BigDecimal high = referencePrice.multiply(BigDecimal.ONE.add(priceBand));
            if (price.compareTo(low) < 0 || price.compareTo(high) > 0) {
                return "Price " + plain(price) + " is more than " + percent(priceBand)
                        + " away from the last trade " + plain(referencePrice) + " (allowed "
                        + plain(roundToTick(low, RoundingMode.CEILING)) + " to "
                        + plain(roundToTick(high, RoundingMode.FLOOR)) + ")";
            }
        }
        return null;
    }

    /**
     * The worst price a MARKET order may fill at: {@code reference} moved by the protection
     * fraction against the order (up for a buy, down for a sell), kept on the tick grid.
     * Null when there is no protection or no reference price.
     */
    public BigDecimal marketProtectionLimit(OrderSide side, BigDecimal reference) {
        if (marketProtection == null || reference == null || reference.signum() <= 0) return null;
        return side == OrderSide.BUY
                ? roundToTick(reference.multiply(BigDecimal.ONE.add(marketProtection)), RoundingMode.FLOOR)
                : roundToTick(reference.multiply(BigDecimal.ONE.subtract(marketProtection)), RoundingMode.CEILING);
    }

    private BigDecimal roundToTick(BigDecimal price, RoundingMode mode) {
        if (tickSize == null) return price.stripTrailingZeros();
        return price.divide(tickSize, 0, mode).multiply(tickSize).stripTrailingZeros();
    }

    private static boolean isMultiple(BigDecimal value, BigDecimal step) {
        return value.remainder(step).signum() == 0;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String percent(BigDecimal fraction) {
        return plain(fraction.movePointRight(2)) + "%";
    }

    private static void requirePositive(BigDecimal v, String name) {
        if (v != null && v.signum() <= 0) throw new IllegalArgumentException(name + " must be positive");
    }
}
