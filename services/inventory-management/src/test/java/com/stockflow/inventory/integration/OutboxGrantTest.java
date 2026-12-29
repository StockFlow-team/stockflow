package com.stockflow.inventory.integration;

import org.flywaydb.core.Flyway;

import org.junit.jupiter.api.Test;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reproduces QA, where the application role is not the migration role.
 */
@Testcontainers
class OutboxGrantTest {

    private static final String ROLE = "stockflow_inventory_app";

    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:17-bookworm");

    @Test
    void shouldLetTheQaApplicationRoleUseTheOutbox() {

        var owner = new DriverManagerDataSource(
                postgres.getJdbcUrl(),
                postgres.getUsername(),
                postgres.getPassword()
        );

        JdbcClient.create(owner)
                .sql("CREATE ROLE " + ROLE + " LOGIN PASSWORD 'test'")
                .update();

        Flyway.configure().dataSource(owner).load().migrate();

        JdbcClient app = JdbcClient.create(new DriverManagerDataSource(
                postgres.getJdbcUrl(), ROLE, "test"
        ));

        app.sql("""
                INSERT INTO outbox_events (
                    event_id, tenant_id, topic,
                    message_key, payload, created_at
                )
                VALUES (
                    gen_random_uuid(), gen_random_uuid(), 'topic',
                    'key', '{}', now()
                )
                """).update();

        int updated = app.sql("""
                UPDATE outbox_events
                SET published_at = now()
                WHERE published_at IS NULL
                """).update();

        assertThat(updated).isEqualTo(1);
    }
}
