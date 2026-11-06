-- Phase 4c: STOP / STOP_LIMIT orders carry a stop price; LIMIT orders a time in force
-- (GTC / IOC / FOK). Existing orders were all good-till-cancelled.

ALTER TABLE orders ADD COLUMN stop_price numeric(19,4);
ALTER TABLE orders ADD COLUMN time_in_force character varying(255) NOT NULL DEFAULT 'GTC';
