package com.stockflow.notification.domain.exception;

public class DeliveryNotFoundException extends RuntimeException {
    public DeliveryNotFoundException() {
        super("The notification does not exist");
    }
}
