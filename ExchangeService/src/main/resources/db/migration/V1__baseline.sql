-- Baseline schema for exchangedb (as Hibernate created it before Flyway).
-- Existing databases are baselined at this version and skip it; new ones run it.
-- Enum CHECK constraints are deliberately absent: the Java enums are the source of truth.

CREATE TABLE order_audit_log (
    id character varying(255) NOT NULL,
    client_id character varying(255) NOT NULL,
    event_at timestamp(6) with time zone NOT NULL,
    instrument_id character varying(255) NOT NULL,
    order_id character varying(255) NOT NULL,
    price numeric(19,8),
    quantity numeric(19,8) NOT NULL,
    reject_reason character varying(255),
    remaining_qty numeric(19,8),
    sequence_number bigint NOT NULL,
    order_side character varying(255) NOT NULL,
    order_status character varying(255) NOT NULL,
    order_type character varying(255) NOT NULL
);

CREATE TABLE trades (
    trade_id character varying(255) NOT NULL,
    aggressor_side character varying(255) NOT NULL,
    executed_at timestamp(6) with time zone NOT NULL,
    execution_price numeric(19,8) NOT NULL,
    instrument_id character varying(255) NOT NULL,
    maker_client_id character varying(255) NOT NULL,
    maker_order_id character varying(255) NOT NULL,
    quantity numeric(19,8) NOT NULL,
    sequence_number bigint NOT NULL,
    taker_client_id character varying(255) NOT NULL,
    taker_order_id character varying(255) NOT NULL
);

ALTER TABLE ONLY order_audit_log
    ADD CONSTRAINT order_audit_log_pkey PRIMARY KEY (id);

ALTER TABLE ONLY trades
    ADD CONSTRAINT trades_pkey PRIMARY KEY (trade_id);

ALTER TABLE ONLY trades
    ADD CONSTRAINT ukq8akp2atw8mhqcu7xdh8flbjm UNIQUE (sequence_number);

CREATE INDEX idx_audit_client_id ON order_audit_log USING btree (client_id);

CREATE INDEX idx_audit_event_at ON order_audit_log USING btree (event_at);

CREATE INDEX idx_audit_instrument ON order_audit_log USING btree (instrument_id);

CREATE INDEX idx_audit_order_id ON order_audit_log USING btree (order_id);

CREATE INDEX idx_trades_executed_at ON trades USING btree (executed_at);

CREATE INDEX idx_trades_instrument ON trades USING btree (instrument_id);

CREATE INDEX idx_trades_maker ON trades USING btree (maker_order_id);

CREATE INDEX idx_trades_taker ON trades USING btree (taker_order_id);
