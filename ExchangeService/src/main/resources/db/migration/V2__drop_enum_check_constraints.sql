-- Hibernate adds a CHECK listing each @Enumerated column's values at table creation and never
-- updates it, so adding an enum value later breaks every write of it. Drop them; the Java enums
-- are the source of truth. (No-op on databases created from V1.)

ALTER TABLE order_audit_log DROP CONSTRAINT IF EXISTS order_audit_log_order_side_check;
ALTER TABLE order_audit_log DROP CONSTRAINT IF EXISTS order_audit_log_order_status_check;
ALTER TABLE order_audit_log DROP CONSTRAINT IF EXISTS order_audit_log_order_type_check;
ALTER TABLE trades DROP CONSTRAINT IF EXISTS trades_aggressor_side_check;
