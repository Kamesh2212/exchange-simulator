// The exchange's trading rules, as configured by default (exchange.rules.* in the config repo).
// The exchange enforces them; the web app only uses them to warn early and to estimate fees.

export const TICK_SIZE = 0.01;
export const MAKER_FEE_RATE = 0.0002; // 0.02%: an order that rests in the book and is traded against
export const TAKER_FEE_RATE = 0.001; // 0.10%: an order that trades immediately

/** Fee for trading {@code notional} worth at the given rate, rounded to the penny for display. */
export function fee(notional: number, rate: number): number {
  return Math.round(notional * rate * 100) / 100;
}

/** True when {@code price} is a whole number of ticks (allowing for floating-point noise). */
export function onTick(price: number, tick = TICK_SIZE): boolean {
  const steps = price / tick;
  return Math.abs(steps - Math.round(steps)) < 1e-6;
}

/** Cash a BUY sets aside: what it may cost plus the most it could pay in fees (taker rate). */
export function buyReservation(notional: number): number {
  return notional * (1 + TAKER_FEE_RATE);
}

/** A backtest saved before the exchange charged fees has no feesPaid figure. */
export function isPreFees(metrics: { feesPaid?: number | null }): boolean {
  return metrics.feesPaid === undefined || metrics.feesPaid === null;
}
