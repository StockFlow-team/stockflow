package com.stockflow.alert.domain.exception;

public class AlertNotFoundException extends RuntimeException {
    public AlertNotFoundException() {
        super("The alert does not exist");
    }
}
