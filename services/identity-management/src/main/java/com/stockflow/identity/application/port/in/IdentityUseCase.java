package com.stockflow.identity.application.port.in;

import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;

import java.util.UUID;

public interface IdentityUseCase {
    Identity register(Email email, String displayName, String password);
    AccessToken login(Email email, String password);
    Identity current(UUID userId, UUID tenantId);

    record AccessToken(String accessToken, String tokenType, long expiresIn) {
        @Override
        public String toString() {
            return "AccessToken[redacted]";
        }
    }

    final class DuplicateIdentity extends RuntimeException {}
    final class Unauthenticated extends RuntimeException {}
}
