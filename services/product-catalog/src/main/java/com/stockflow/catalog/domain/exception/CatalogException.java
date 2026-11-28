
package com.stockflow.catalog.domain.exception;

public final class CatalogException extends RuntimeException {

    public enum Code {
        PRODUCT_NOT_FOUND,
        DUPLICATE_SKU,
        INACTIVE_PRODUCT,
        CONCURRENT_MODIFICATION
    }

    private final Code code;

    public CatalogException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
