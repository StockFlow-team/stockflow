CREATE TABLE alerts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    condition VARCHAR(20) NOT NULL CHECK (condition IN ('LOW_STOCK')),
    status VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 0 AND 1000000000000),
    threshold INTEGER NOT NULL CHECK (threshold BETWEEN 0 AND 1000000000),
    opened_at TIMESTAMPTZ NOT NULL,
    acknowledged_at TIMESTAMPTZ,
    acknowledged_by TEXT,
    resolved_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,

    -- An alert can be resolved with or without a previous acknowledgement.
    CONSTRAINT ck_alerts_acknowledged CHECK (
        (acknowledged_at IS NULL) = (acknowledged_by IS NULL)
        AND (status <> 'OPEN' OR acknowledged_at IS NULL)
        AND (status <> 'ACKNOWLEDGED' OR acknowledged_at IS NOT NULL)
    ),
    CONSTRAINT ck_alerts_resolved CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_alerts_active
    ON alerts (tenant_id, product_id, condition)
    WHERE status <> 'RESOLVED';

CREATE INDEX idx_alerts_tenant_opened
    ON alerts (tenant_id, opened_at DESC, id DESC);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE outbox_messages (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_id UUID NOT NULL UNIQUE,
    tenant_id UUID NOT NULL,
    queue VARCHAR(200) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_messages_pending
    ON outbox_messages (id)
    WHERE published_at IS NULL;
