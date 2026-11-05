-- Phase 4a: every trade records the fee each side paid (maker / taker rates).
-- Trades from before fees existed keep 0.

ALTER TABLE trades ADD COLUMN taker_fee numeric(19,4) NOT NULL DEFAULT 0;
ALTER TABLE trades ADD COLUMN maker_fee numeric(19,4) NOT NULL DEFAULT 0;
