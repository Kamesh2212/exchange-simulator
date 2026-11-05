-- Baseline schema for marketdatadb (as Hibernate created it before Flyway).
-- Existing databases are baselined at this version and skip it; new ones run it.
-- Enum CHECK constraints are deliberately absent: the Java enums are the source of truth.

CREATE TABLE price_history (
    id uuid NOT NULL,
    high numeric(19,4),
    low numeric(19,4),
    open numeric(19,4),
    price numeric(19,4) NOT NULL,
    symbol character varying(255) NOT NULL,
    "timestamp" timestamp(6) without time zone NOT NULL,
    volume bigint
);

ALTER TABLE ONLY price_history
    ADD CONSTRAINT price_history_pkey PRIMARY KEY (id);
