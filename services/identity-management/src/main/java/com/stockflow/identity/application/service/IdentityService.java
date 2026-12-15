package com.stockflow.identity.application.service;

import com.stockflow.identity.application.port.in.IdentityUseCase;
import com.stockflow.identity.application.port.out.IdentityRepository;
import com.stockflow.identity.application.port.out.Passwords;
import com.stockflow.identity.application.port.out.TokenIssuer;
import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;

import java.util.UUID;

public class IdentityService implements IdentityUseCase {
    private final IdentityRepository repository;
    private final Passwords passwords;
    private final TokenIssuer issuer;
    private final String dummyHash;

    public IdentityService(IdentityRepository repository, Passwords passwords, TokenIssuer issuer) {
        this.repository = repository;
        this.passwords = passwords;
        this.issuer = issuer;
        this.dummyHash = passwords.hash(UUID.randomUUID().toString());
    }

    @Override
    public Identity register(Email email, String displayName, String password) {
        Identity identity = Identity.register(email, displayName);
        if (!repository.create(identity, passwords.hash(password))) {
            throw new DuplicateIdentity();
        }
        return identity;
    }

    @Override
    public AccessToken login(Email email, String password) {
        var credentials = repository.findCredentials(email);
        // Perform one Argon2 verification even when the identity does not exist.
        String hash = credentials.map(IdentityRepository.Credentials::passwordHash).orElse(dummyHash);
        if (!passwords.matches(password, hash)) {
            throw new Unauthenticated();
        }
        Identity identity = credentials.map(IdentityRepository.Credentials::identity)
                .filter(Identity::active)
                .orElseThrow(Unauthenticated::new);
        return issuer.issue(identity);
    }

    @Override
    public Identity current(UUID userId, UUID tenantId) {
        return repository.find(userId, tenantId)
                .filter(Identity::active)
                .orElseThrow(Unauthenticated::new);
    }
}
