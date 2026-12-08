-- Accounts, holdings and orders, plus the transactional outbox.
-- Money is NUMERIC (exact decimal), never floating point.

CREATE TABLE accounts (
    id            VARCHAR(64)   PRIMARY KEY,
    cash          NUMERIC(15,2) NOT NULL CHECK (cash >= 0),
    starting_cash NUMERIC(15,2) NOT NULL
);

CREATE TABLE holdings (
    id         BIGSERIAL     PRIMARY KEY,
    account_id VARCHAR(64)   NOT NULL REFERENCES accounts (id),
    symbol     VARCHAR(16)   NOT NULL,
    quantity   INTEGER       NOT NULL CHECK (quantity > 0),
    cost       NUMERIC(15,2) NOT NULL,
    CONSTRAINT uq_holdings_account_symbol UNIQUE (account_id, symbol)
);

CREATE TABLE orders (
    id         BIGSERIAL     PRIMARY KEY,
    account_id VARCHAR(64)   NOT NULL REFERENCES accounts (id),
    symbol     VARCHAR(16)   NOT NULL,
    side       VARCHAR(4)    NOT NULL,
    quantity   INTEGER       NOT NULL CHECK (quantity > 0),
    price      NUMERIC(15,2),
    total      NUMERIC(15,2),
    status     VARCHAR(16)   NOT NULL,
    message    VARCHAR(500),
    created_at TIMESTAMPTZ   NOT NULL,
    updated_at TIMESTAMPTZ   NOT NULL
);
CREATE INDEX idx_orders_account_id ON orders (account_id, id DESC);

-- Rows are written in the same transaction as the business change and
-- published to Kafka afterwards by OutboxRelay.
CREATE TABLE outbox (
    id             BIGSERIAL     PRIMARY KEY,
    aggregate_type VARCHAR(64)   NOT NULL,
    aggregate_id   VARCHAR(64)   NOT NULL,
    topic          VARCHAR(255)  NOT NULL,
    message_key    VARCHAR(255)  NOT NULL,
    payload        TEXT          NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL,
    published_at   TIMESTAMPTZ,
    attempts       INTEGER       NOT NULL DEFAULT 0,
    last_error     VARCHAR(1000)
);
-- Small partial index: only the rows still waiting to be published.
CREATE INDEX idx_outbox_unpublished ON outbox (id) WHERE published_at IS NULL;

INSERT INTO accounts (id, cash, starting_cash) VALUES ('default-account', 100000.00, 100000.00);
