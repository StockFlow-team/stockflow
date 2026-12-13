CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (email = lower(btrim(email)) AND email <> ''),
    CHECK (btrim(display_name) <> ''),
    CHECK (password_hash LIKE '$argon2id$%')
);

CREATE TABLE tenant_memberships (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    tenant_id UUID NOT NULL,
    role VARCHAR(16) NOT NULL CHECK (role IN ('OWNER', 'MANAGER', 'VIEWER')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, tenant_id)
);

CREATE INDEX memberships_by_tenant ON tenant_memberships (tenant_id, user_id);

-- Login has no tenant selector in the first release.
CREATE UNIQUE INDEX one_active_membership_per_user
    ON tenant_memberships (user_id) WHERE status = 'ACTIVE';
