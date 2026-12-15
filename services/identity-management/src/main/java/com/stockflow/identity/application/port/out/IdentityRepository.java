package com.stockflow.identity.application.port.out;

import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;

import java.util.Optional;
import java.util.UUID;

public interface IdentityRepository {
    boolean create(Identity identity, String passwordHash);
    Optional<Credentials> findCredentials(Email email);
    Optional<Identity> find(UUID userId, UUID tenantId);

    record Credentials(Identity identity, String passwordHash) {
        @Override
        public String toString() {
            return "Credentials[redacted]";
        }
    }
}
