-- Baseline schema for instrumentdb (as Hibernate created it before Flyway).
-- Existing databases are baselined at this version and skip it; new ones run it.
-- Enum CHECK constraints are deliberately absent: the Java enums are the source of truth.

CREATE TABLE instruments (
    id uuid NOT NULL,
    active boolean NOT NULL,
    created_at timestamp(6) without time zone,
    currency character varying(255) NOT NULL,
    exchange character varying(255) NOT NULL,
    instrument_type character varying(255) NOT NULL,
    lot_size numeric(38,2) NOT NULL,
    name character varying(255) NOT NULL,
    reference_price numeric(19,8),
    symbol character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone
);

ALTER TABLE ONLY instruments
    ADD CONSTRAINT instruments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY instruments
    ADD CONSTRAINT ukny4j5wlr541f4ofjoe66o5bym UNIQUE (symbol);
