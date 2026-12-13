CREATE TABLE product_batches (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    batch_code VARCHAR(64) NOT NULL CHECK (batch_code COLLATE "C" ~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'),
    manufactured_on DATE,
    expires_on DATE NOT NULL,
    closed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (manufactured_on IS NULL OR manufactured_on <= expires_on),
    UNIQUE (tenant_id, product_id, batch_code)
);

CREATE INDEX batches_by_expiration ON product_batches (tenant_id, expires_on, id);
CREATE INDEX batches_by_product ON product_batches (tenant_id, product_id, expires_on, id);

CREATE TABLE expiration_settings (
    tenant_id UUID PRIMARY KEY,
    warning_days INTEGER NOT NULL DEFAULT 7 CHECK (warning_days BETWEEN 1 AND 365),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
