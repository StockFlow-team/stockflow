package com.stockflow.notification.adapter.out.persistence;

import com.stockflow.notification.application.port.out.PendingMessages;
import com.stockflow.notification.domain.model.DeliveryStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
public class JdbcPendingDeliveries implements PendingMessages {
    // Prometheus waits 10 seconds for all the metrics, and the connection pool can already use 5.
    private static final int QUERY_TIMEOUT_SECONDS = 2;

    private final JdbcClient jdbc;

    public JdbcPendingDeliveries(DataSource dataSource) {
        var template = new JdbcTemplate(dataSource);
        template.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
        this.jdbc = JdbcClient.create(template);
    }

    @Override
    public long count() {
        return jdbc.sql("SELECT count(*) FROM deliveries WHERE status = :status")
                .param("status", DeliveryStatus.PENDING.name()).query(Long.class).single();
    }
}
