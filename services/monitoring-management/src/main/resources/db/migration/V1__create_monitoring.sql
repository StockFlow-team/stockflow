CREATE TABLE monitoring_settings (
    tenant_id UUID PRIMARY KEY,
    low_stock_threshold INTEGER NOT NULL CHECK (low_stock_threshold BETWEEN 0 AND 1000000000),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_rules (
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    low_stock_threshold INTEGER NOT NULL CHECK (low_stock_threshold BETWEEN 0 AND 1000000000),
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, product_id)
);

CREATE TABLE product_stock (
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 0 AND 1000000000000),
    low_stock BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, product_id)
);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE outbox_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    tenant_id UUID NOT NULL,
    topic VARCHAR(200) NOT NULL,
    message_key VARCHAR(200) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_events_pending
    ON outbox_events (id)
    WHERE published_at IS NULL;
