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

-- In QA the application role differs from the migration role and receives
-- its table grants one by one. The role does not exist in local databases.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM pg_roles
        WHERE rolname = 'stockflow_inventory_app'
    ) THEN
        GRANT SELECT, INSERT, UPDATE
            ON outbox_events
            TO stockflow_inventory_app;
    END IF;
END;
$$;
