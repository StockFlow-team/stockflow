package com.stockflow.replenishment.configuration;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Arrays;
import java.util.UUID;

public final class JwtIdentity {

    private JwtIdentity() {
    }

    public static UUID tenantId(Jwt jwt) {
        Object claim = jwt.getClaims().get("tenant_id");

        if (!(claim instanceof String value)) {
            throw new IllegalArgumentException(
                    "A valid tenant_id claim is required"
            );
        }

        UUID tenantId = UUID.fromString(value);

        if (!tenantId.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException(
                    "Tenant ID must use canonical UUID format"
            );
        }

        return tenantId;
    }

    public static boolean hasScope(Jwt jwt, String requiredScope) {
        Object claim = jwt.getClaims().get("scope");

        if (!(claim instanceof String scopes)) {
            return false;
        }

        return Arrays.asList(scopes.split("\\s+"))
                .contains(requiredScope);
    }
}
