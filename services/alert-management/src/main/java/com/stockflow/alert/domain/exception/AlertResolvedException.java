package com.stockflow.alert.domain.exception;

public class AlertResolvedException extends RuntimeException {
    public AlertResolvedException() {
        super("A resolved alert cannot be acknowledged");
    }
}
