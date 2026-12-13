package com.stockflow.expiration.domain.exception;

public final class ExpirationException extends RuntimeException {
    public enum Code {
        PRODUCT_NOT_FOUND, INACTIVE_PRODUCT, BATCH_NOT_FOUND, DUPLICATE_BATCH,
        CLOSED_BATCH, CATALOG_UNAVAILABLE, CATALOG_ACCESS_DENIED, UNAUTHENTICATED
    }

    private final Code code;

    public ExpirationException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
