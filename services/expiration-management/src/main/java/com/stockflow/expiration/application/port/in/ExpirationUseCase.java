package com.stockflow.expiration.application.port.in;

import com.stockflow.expiration.domain.model.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ExpirationUseCase {
    BatchView register(UUID tenant, UUID product, BatchDetails details);
    BatchView find(UUID tenant, UUID id);
    List<BatchView> list(UUID tenant, UUID product, ExpirationStatus status, int limit, int offset);
    BatchView update(UUID tenant, UUID id, BatchDetails details);
    BatchView close(UUID tenant, UUID id);
    ExpirationSettings settings(UUID tenant);
    ExpirationSettings configure(UUID tenant, ExpirationSettings settings);
    Summary summary(UUID tenant);

    record BatchView(ProductBatch batch, ExpirationStatus status) {}
    record Summary(LocalDate asOf, int warningDays, long valid, long expiringSoon,
                   long expiresToday, long expired, long closed) {}
}
