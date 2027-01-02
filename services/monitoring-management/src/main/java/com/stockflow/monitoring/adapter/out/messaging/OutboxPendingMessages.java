package com.stockflow.monitoring.adapter.out.messaging;

import com.stockflow.monitoring.application.port.out.PendingMessages;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
public class OutboxPendingMessages implements PendingMessages {
    // Prometheus waits 10 seconds for all the metrics, and the connection pool can already use 5.
    private static final int QUERY_TIMEOUT_SECONDS = 2;

    private final JdbcClient jdbc;

    public OutboxPendingMessages(DataSource dataSource) {
        var template = new JdbcTemplate(dataSource);
        template.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
        this.jdbc = JdbcClient.create(template);
    }

    @Override
    public long count() {
        return jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL").query(Long.class).single();
    }
}
