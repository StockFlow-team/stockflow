package com.stockflow.expiration.application.port.out;

import java.util.UUID;

public interface ProductGateway {

    boolean isActive(
            UUID tenantId,
            UUID productId
    );
}
