package com.stockflow.inventory.domain.exception;

public final class InventoryException extends RuntimeException {

    public enum Code {
        PRODUCT_NOT_FOUND,
        INACTIVE_PRODUCT,
        INVENTORY_NOT_FOUND,
        INSUFFICIENT_STOCK,
        STOCK_LIMIT_EXCEEDED,
        IDEMPOTENCY_CONFLICT,
        CATALOG_UNAVAILABLE,
        CATALOG_ACCESS_DENIED,
        UNAUTHENTICATED
    }

    private final Code code;

    public InventoryException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
