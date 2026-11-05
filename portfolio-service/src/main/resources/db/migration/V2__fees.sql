-- Phase 4a: total exchange fees paid per portfolio (already included in cash and realized P&L).

ALTER TABLE portfolios ADD COLUMN fees_paid numeric(19,4) NOT NULL DEFAULT 0;
