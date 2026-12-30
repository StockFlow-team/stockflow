package com.stockflow.replenishment.domain.exception;

public class SuggestionFinishedException extends RuntimeException {
    public SuggestionFinishedException() {
        super("A finished suggestion cannot change");
    }
}
