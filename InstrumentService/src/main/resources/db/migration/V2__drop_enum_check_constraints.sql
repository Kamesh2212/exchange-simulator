-- Hibernate adds a CHECK listing each @Enumerated column's values at table creation and never
-- updates it, so adding an enum value later breaks every write of it. Drop them; the Java enums
-- are the source of truth. (No-op on databases created from V1.)

ALTER TABLE instruments DROP CONSTRAINT IF EXISTS instruments_instrument_type_check;
