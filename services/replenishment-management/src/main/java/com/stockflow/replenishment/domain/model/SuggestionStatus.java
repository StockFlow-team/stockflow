package com.stockflow.replenishment.domain.model;

public enum SuggestionStatus {
    /** Waits for the user and follows the stock. It is the only one that can change. */
    PENDING,
    ACCEPTED,
    DISMISSED,
    /** The product left low stock before the user decided. */
    CLOSED
}
