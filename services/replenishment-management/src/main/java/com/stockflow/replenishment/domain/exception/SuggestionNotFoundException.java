package com.stockflow.replenishment.domain.exception;

public class SuggestionNotFoundException extends RuntimeException {
    public SuggestionNotFoundException() {
        super("The suggestion does not exist");
    }
}
