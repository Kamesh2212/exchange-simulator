-- Hibernate adds a CHECK listing each @Enumerated column's values at table creation and never
-- updates it, so adding an enum value later breaks every write of it. Drop them; the Java enums
-- are the source of truth. (No-op on databases created from V1.)

ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_order_type_check;
ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_side_check;
ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_status_check;
