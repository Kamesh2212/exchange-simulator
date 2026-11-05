-- Phase 4a: the exchange reports a fee with every fill (FIX Commission, tag 12).
-- Each execution keeps its fee; each order keeps the total. Older rows had no fees: 0.

ALTER TABLE order_executions ADD COLUMN fee numeric(19,4) NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN fees_paid numeric(19,4) NOT NULL DEFAULT 0;
