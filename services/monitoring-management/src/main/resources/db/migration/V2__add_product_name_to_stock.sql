-- Last name and SKU that a stock event carried. NULL means unknown.
ALTER TABLE product_stock
    ADD COLUMN product_name VARCHAR(150),
    ADD COLUMN product_sku VARCHAR(64);
