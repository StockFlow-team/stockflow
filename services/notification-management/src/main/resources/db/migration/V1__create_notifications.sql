CREATE TABLE notification_settings (
    tenant_id UUID PRIMARY KEY,
    recipient_email VARCHAR(254),
    enabled BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT ck_notification_settings_recipient CHECK (NOT enabled OR recipient_email IS NOT NULL)
);

-- The ID is the messageId of the request, so a repeated message finds its row.
CREATE TABLE deliveries (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    alert_id UUID NOT NULL,
    product_id UUID NOT NULL,
    product_name VARCHAR(150),
    product_sku VARCHAR(64),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 0 AND 1000000000000),
    threshold INTEGER NOT NULL CHECK (threshold BETWEEN 0 AND 1000000000),
    recipient_email VARCHAR(254),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    attempts INTEGER NOT NULL CHECK (attempts >= 0),
    next_attempt_at TIMESTAMPTZ,
    last_error VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    sent_at TIMESTAMPTZ,

    CONSTRAINT ck_deliveries_pending CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT ck_deliveries_sent CHECK (
        (status = 'SENT') = (sent_at IS NOT NULL)
        AND (status <> 'SENT' OR recipient_email IS NOT NULL)
    )
);

CREATE INDEX idx_deliveries_tenant_created
    ON deliveries (tenant_id, created_at DESC, id DESC);
