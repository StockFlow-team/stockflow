package com.stockflow.expiration.domain.model;

import java.time.LocalDate;
import java.util.Objects;

public record BatchDetails(BatchCode code, LocalDate manufacturedOn, LocalDate expiresOn) {
    public BatchDetails {
        Objects.requireNonNull(code);
        if (expiresOn == null || expiresOn.getYear() < 1 || expiresOn.getYear() > 9999
                || (manufacturedOn != null && (manufacturedOn.getYear() < 1 || manufacturedOn.isAfter(expiresOn)))) {
            throw new IllegalArgumentException("Invalid manufacturing or expiration date");
        }
    }
}
