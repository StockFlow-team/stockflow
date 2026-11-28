
CREATE TABLE products (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000) NOT NULL DEFAULT '',
    category VARCHAR(100) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT uk_products_tenant_sku
        UNIQUE (tenant_id, sku),

    CONSTRAINT ck_products_sku
        CHECK (sku ~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'),

    CONSTRAINT ck_products_name
        CHECK (LENGTH(TRIM(name)) > 0),

    CONSTRAINT ck_products_category
        CHECK (LENGTH(TRIM(category)) > 0),

    CONSTRAINT ck_products_version
        CHECK (version >= 0)
);

CREATE INDEX idx_products_tenant_created
    ON products (tenant_id, created_at DESC, id DESC);
