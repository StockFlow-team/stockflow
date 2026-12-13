package com.stockflow.identity.domain.model;

import java.util.UUID;

public record User(UUID id, Email email, String displayName, Status status) {
}
