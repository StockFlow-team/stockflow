CREATE TABLE replenishment_settings (
    tenant_id UUID PRIMARY KEY,
    target_stock INTEGER NOT NULL CHECK (target_stock BETWEEN 1 AND 1000000000),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE product_targets (
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    target_stock INTEGER NOT NULL CHECK (target_stock BETWEEN 1 AND 1000000000),
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, product_id)
);

-- What the events said about each product. "suggested" tells whether the current
-- low-stock period already had a suggestion.
CREATE TABLE product_stock (
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    product_name VARCHAR(150),
    product_sku VARCHAR(64),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 0 AND 1000000000000),
    low_stock BOOLEAN NOT NULL,
    threshold INTEGER CHECK (threshold BETWEEN 0 AND 1000000000),
    suggested BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, product_id),

    CONSTRAINT ck_product_stock_low CHECK (NOT low_stock OR threshold IS NOT NULL),
    CONSTRAINT ck_product_stock_suggested CHECK (NOT suggested OR low_stock)
);

-- target_stock is the effective target, which is always above the threshold.
CREATE TABLE suggestions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    product_name VARCHAR(150),
    product_sku VARCHAR(64),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'DISMISSED', 'CLOSED')),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 0 AND 1000000000000),
    threshold INTEGER NOT NULL CHECK (threshold BETWEEN 0 AND 1000000000),
    target_stock INTEGER NOT NULL CHECK (target_stock BETWEEN 1 AND 1000000001),
    suggested_units INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    decided_by TEXT,
    closed_at TIMESTAMPTZ,

    CONSTRAINT ck_suggestions_units CHECK (
        target_stock > threshold AND suggested_units = GREATEST(1, target_stock - quantity)
    ),
    CONSTRAINT ck_suggestions_decided CHECK (
        (decided_at IS NULL) = (decided_by IS NULL)
        AND (status IN ('ACCEPTED', 'DISMISSED')) = (decided_at IS NOT NULL)
    ),
    CONSTRAINT ck_suggestions_closed CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_suggestions_pending
    ON suggestions (tenant_id, product_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_suggestions_tenant_created
    ON suggestions (tenant_id, created_at DESC, id DESC);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);
