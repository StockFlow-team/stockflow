package com.stockflow.expiration.application.service;

import com.stockflow.expiration.application.port.in.ExpirationUseCase;
import com.stockflow.expiration.application.port.out.BatchRepository;
import com.stockflow.expiration.application.port.out.ProductGateway;
import com.stockflow.expiration.domain.exception.ExpirationException;
import com.stockflow.expiration.domain.model.*;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static com.stockflow.expiration.domain.exception.ExpirationException.Code.*;
import static com.stockflow.expiration.domain.model.ExpirationStatus.*;

public class ExpirationService implements ExpirationUseCase {
    private final BatchRepository repository;
    private final ProductGateway catalog;
    private final Clock clock;

    public ExpirationService(BatchRepository repository, ProductGateway catalog, Clock clock) {
        this.repository = repository;
        this.catalog = catalog;
        this.clock = clock;
    }

    @Override
    public BatchView register(UUID tenant, UUID product, BatchDetails details) {
        if (!catalog.isActive(tenant, product)) {
            throw new ExpirationException(INACTIVE_PRODUCT, "Product is inactive");
        }
        var window = window(tenant);
        return view(repository.insert(tenant, product, details), window);
    }

    @Override
    public BatchView find(UUID tenant, UUID id) {
        return view(required(tenant, id), window(tenant));
    }

    @Override
    public List<BatchView> list(UUID tenant, UUID product, ExpirationStatus status, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10000) {
            throw new IllegalArgumentException("Invalid pagination");
        }
        var window = window(tenant);
        return repository.list(tenant, product, status, window, limit, offset)
                .stream().map(batch -> view(batch, window)).toList();
    }

    @Override
    public BatchView update(UUID tenant, UUID id, BatchDetails details) {
        var window = window(tenant);
        var batch = repository.updateOpen(tenant, id, details).orElseThrow(() ->
                repository.find(tenant, id).isPresent()
                        ? new ExpirationException(CLOSED_BATCH, "A closed batch cannot be edited")
                        : notFound());
        return view(batch, window);
    }

    @Override
    public BatchView close(UUID tenant, UUID id) {
        var batch = repository.closeOpen(tenant, id).orElseGet(() -> required(tenant, id));
        return new BatchView(batch, CLOSED);
    }

    @Override
    public ExpirationSettings settings(UUID tenant) {
        return repository.settings(tenant);
    }

    @Override
    public ExpirationSettings configure(UUID tenant, ExpirationSettings settings) {
        repository.configure(tenant, settings);
        return settings;
    }

    @Override
    public Summary summary(UUID tenant) {
        var window = window(tenant);
        var totals = repository.counts(tenant, window);
        return new Summary(window.asOf(), window.settings().warningDays(), totals.get(VALID),
                totals.get(EXPIRING_SOON), totals.get(EXPIRES_TODAY), totals.get(EXPIRED), totals.get(CLOSED));
    }

    private ProductBatch required(UUID tenant, UUID id) {
        return repository.find(tenant, id).orElseThrow(ExpirationService::notFound);
    }

    private static ExpirationException notFound() {
        return new ExpirationException(BATCH_NOT_FOUND, "Batch was not found for the tenant");
    }

    private ExpirationWindow window(UUID tenant) {
        return ExpirationWindow.at(clock, settings(tenant));
    }

    private static BatchView view(ProductBatch batch, ExpirationWindow window) {
        return new BatchView(batch, batch.status(window));
    }
}
