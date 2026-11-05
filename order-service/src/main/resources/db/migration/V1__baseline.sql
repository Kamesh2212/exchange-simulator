-- Baseline schema for orderdb (as Hibernate created it before Flyway).
-- Existing databases are baselined at this version and skip it; new ones run it.
-- Enum CHECK constraints are deliberately absent: the Java enums are the source of truth.

CREATE TABLE order_executions (
    id uuid NOT NULL,
    exec_id character varying(255) NOT NULL,
    executed_at timestamp(6) without time zone,
    order_id uuid NOT NULL,
    price numeric(19,4) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    release_cash numeric(19,4),
    settled boolean DEFAULT true NOT NULL
);

CREATE TABLE orders (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone,
    executed_at timestamp(6) without time zone,
    executed_price numeric(19,4),
    failure_reason character varying(255),
    instrument_id uuid NOT NULL,
    order_type character varying(255) NOT NULL,
    portfolio_id uuid NOT NULL,
    price numeric(19,4),
    quantity numeric(19,4) NOT NULL,
    side character varying(255) NOT NULL,
    status character varying(255) NOT NULL,
    symbol character varying(255) NOT NULL,
    total_value numeric(19,4),
    user_id uuid NOT NULL,
    version bigint,
    filled_quantity numeric(19,4) DEFAULT 0 NOT NULL,
    reservation_released boolean DEFAULT false NOT NULL,
    reserved_cash numeric(19,4),
    reserved_cash_released numeric(19,4) DEFAULT 0 NOT NULL,
    reservation_returned boolean DEFAULT true NOT NULL
);

ALTER TABLE ONLY order_executions
    ADD CONSTRAINT order_executions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY order_executions
    ADD CONSTRAINT uk_order_executions_exec_id UNIQUE (exec_id);
