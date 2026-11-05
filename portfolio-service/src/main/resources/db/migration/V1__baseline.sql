-- Baseline schema for portfoliodb (as Hibernate created it before Flyway).
-- Existing databases are baselined at this version and skip it; new ones run it.
-- Enum CHECK constraints are deliberately absent: the Java enums are the source of truth.

CREATE TABLE portfolios (
    id uuid NOT NULL,
    cash_balance numeric(19,4) NOT NULL,
    created_at timestamp(6) without time zone,
    currency character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    user_id uuid NOT NULL,
    version bigint,
    realized_pnl numeric(19,4) DEFAULT 0 NOT NULL,
    reserved_cash numeric(19,4) DEFAULT 0 NOT NULL
);

CREATE TABLE positions (
    id uuid NOT NULL,
    average_cost numeric(19,4) NOT NULL,
    created_at timestamp(6) without time zone,
    instrument_id uuid NOT NULL,
    quantity numeric(19,4) NOT NULL,
    symbol character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    version bigint,
    portfolio_id uuid NOT NULL,
    reserved_quantity numeric(19,4) DEFAULT 0 NOT NULL
);

CREATE TABLE processed_operations (
    idempotency_key character varying(120) NOT NULL,
    processed_at timestamp(6) without time zone
);

ALTER TABLE ONLY portfolios
    ADD CONSTRAINT portfolios_pkey PRIMARY KEY (id);

ALTER TABLE ONLY positions
    ADD CONSTRAINT positions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY processed_operations
    ADD CONSTRAINT processed_operations_pkey PRIMARY KEY (idempotency_key);

ALTER TABLE ONLY portfolios
    ADD CONSTRAINT uk3pln4w3xki4pnsefe063ioh27 UNIQUE (user_id);

ALTER TABLE ONLY positions
    ADD CONSTRAINT fkms4haks2ylos5ml3r4h4i9imv FOREIGN KEY (portfolio_id) REFERENCES portfolios(id);
