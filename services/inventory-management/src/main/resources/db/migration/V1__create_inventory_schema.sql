CREATE TABLE inventory_items (
    tenant_id UUID NOT NULL,
    product_id UUID NOT NULL,
    quantity BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_inventory_items
        PRIMARY KEY (tenant_id, product_id),

    CONSTRAINT ck_inventory_quantity
        CHECK (
            quantity >= 0
            AND quantity <= 1000000000000
        )
);

CREATE TABLE stock_movements (
    tenant_id UUID NOT NULL,
    movement_id UUID NOT NULL,
    product_id UUID NOT NULL,
    type VARCHAR(3) NOT NULL,
    quantity BIGINT NOT NULL,
    quantity_after BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_stock_movements
        PRIMARY KEY (tenant_id, movement_id),

    CONSTRAINT fk_movements_inventory
        FOREIGN KEY (tenant_id, product_id)
        REFERENCES inventory_items (
            tenant_id,
            product_id
        ),

    CONSTRAINT ck_movement_type
        CHECK (type IN ('IN', 'OUT')),

    CONSTRAINT ck_movement_quantity
        CHECK (
            quantity > 0
            AND quantity <= 1000000000
        ),

    CONSTRAINT ck_movement_quantity_after
        CHECK (
            quantity_after >= 0
            AND quantity_after <= 1000000000000
        )
);

CREATE INDEX idx_inventory_tenant_quantity
    ON inventory_items (
        tenant_id,
        quantity,
        product_id
    );

CREATE INDEX idx_movements_tenant_created
    ON stock_movements (
        tenant_id,
        created_at DESC,
        movement_id DESC
    );

CREATE INDEX idx_movements_tenant_product
    ON stock_movements (
        tenant_id,
        product_id,
        created_at DESC,
        movement_id DESC
    );
