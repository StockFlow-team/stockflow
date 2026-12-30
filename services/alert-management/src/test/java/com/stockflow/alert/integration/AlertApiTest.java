package com.stockflow.alert.integration;

import com.stockflow.alert.adapter.in.messaging.ThresholdEventListener;
import com.stockflow.alert.adapter.out.messaging.OutboxMessagePublisher;
import com.stockflow.alert.domain.model.AlertCondition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static com.stockflow.alert.domain.model.ThresholdStatus.CLEARED;
import static com.stockflow.alert.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST behavior with events disabled, as by default. */
class AlertApiTest extends AlertTestSupport {
    @Autowired ApplicationContext context;

    private String open(UUID owner, UUID item) throws Exception {
        change(owner, item, REACHED, 5);
        return call(get(ALERTS).param("productId", item.toString()).param("status", "OPEN"), owner, READ, 200)
                .get(0).get("id").asText();
    }

    @Test
    void doesNotUseTheBrokersByDefault() {
        assertThat(context.getBeanNamesForType(ThresholdEventListener.class)).isEmpty();
        assertThat(context.getBeanNamesForType(OutboxMessagePublisher.class)).isEmpty();
    }

    @Test
    void acknowledgesAnOpenAlertOnce() throws Exception {
        String id = open(tenant, product);
        var opened = ok(get(ALERTS + "/" + id));
        Set<String> fields = new TreeSet<>();
        opened.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("acknowledgedAt", "acknowledgedBy", "condition", "id", "openedAt",
                "productId", "quantity", "resolvedAt", "status", "threshold", "updatedAt");
        assertThat(opened.get("productId").asText()).isEqualTo(product.toString());
        assertThat(opened.get("condition").asText()).isEqualTo("LOW_STOCK");
        assertThat(opened.get("status").asText()).isEqualTo("OPEN");
        assertThat(opened.get("acknowledgedAt").isNull()).isTrue();

        var acknowledged = ok(acknowledge(id));
        assertThat(acknowledged.get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(acknowledged.get("acknowledgedBy").asText()).isEqualTo(USER);
        assertThat(acknowledged.hasNonNull("acknowledgedAt")).isTrue();
        assertThat(ok(get(ALERTS + "/" + id))).isEqualTo(acknowledged);
        assertThat(ok(acknowledge(id))).isEqualTo(acknowledged);
        assertThat(requests(tenant, false)).isOne();
    }

    @Test
    void rejectsTheAcknowledgementOfAResolvedAlert() throws Exception {
        String id = open(tenant, product);
        change(tenant, product, CLEARED, 20);
        var resolved = ok(get(ALERTS + "/" + id));
        assertThat(call(acknowledge(id), tenant, WRITE, 409).get("code").asText()).isEqualTo("ALERT_RESOLVED");
        assertThat(ok(get(ALERTS + "/" + id))).isEqualTo(resolved);
    }

    @Test
    void listsNewestFirstWithFiltersPagesAndSummary() throws Exception {
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        change(tenant, product, REACHED, 1);
        change(tenant, product, CLEARED, 20);
        change(tenant, product, REACHED, 2);
        change(tenant, second, REACHED, 3);
        ok(acknowledge(ok(get(ALERTS)).get(0).get("id").asText()));
        change(tenant, third, REACHED, 4);

        assertThat(summaries()).containsExactly("OPEN 4", "ACKNOWLEDGED 3", "OPEN 2", "RESOLVED 1");
        var all = ok(get(ALERTS));
        assertThat(ok(get(ALERTS).param("status", "OPEN")).findValuesAsText("quantity")).containsExactly("4", "2");
        assertThat(ok(get(ALERTS).param("productId", product.toString())).findValuesAsText("quantity"))
                .containsExactly("2", "1");
        assertThat(ok(get(ALERTS).param("productId", product.toString()).param("status", "RESOLVED"))
                .findValuesAsText("quantity")).containsExactly("1");
        var page = ok(get(ALERTS).param("limit", "2").param("offset", "1"));
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.get(0)).isEqualTo(all.get(1));

        assertThat(ok(get(ALERTS + "/summary")))
                .isEqualTo(json.readTree("{\"open\":2,\"acknowledged\":1,\"resolved\":1}"));
    }

    @Test
    void isolatesTenants() throws Exception {
        UUID other = UUID.randomUUID();
        String id = open(tenant, product);

        assertThat(call(get(ALERTS), other, READ, 200).size()).isZero();
        assertThat(call(get(ALERTS).param("productId", product.toString()), other, READ, 200).size()).isZero();
        assertThat(call(get(ALERTS + "/summary"), other, READ, 200))
                .isEqualTo(json.readTree("{\"open\":0,\"acknowledged\":0,\"resolved\":0}"));
        assertThat(call(get(ALERTS + "/" + id), other, READ, 404).get("code").asText()).isEqualTo("ALERT_NOT_FOUND");
        call(acknowledge(id), other, WRITE, 404);

        // Another tenant can have an alert for the same product ID, and its recovery affects only itself.
        open(other, product);
        change(other, product, CLEARED, 20);
        assertThat(summaries()).containsExactly("OPEN 5");
    }

    @Test
    void theDatabaseAllowsOneActiveAlertPerProductAndCondition() throws Exception {
        open(tenant, product);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO alerts (id, tenant_id, product_id, condition, status, quantity, threshold,
                                    opened_at, acknowledged_at, acknowledged_by, updated_at)
                VALUES (gen_random_uuid(), :tenant, :product, :condition, 'ACKNOWLEDGED', 1, 1,
                        now(), now(), 'x', now())
                """).param("tenant", tenant).param("product", product)
                .param("condition", AlertCondition.LOW_STOCK.name()).update())
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void concurrentEventsOfOneProductOpenOneAlert() throws Exception {
        try (var threads = Executors.newFixedThreadPool(8)) {
            List<Callable<Void>> work = IntStream.range(0, 8).<Callable<Void>>mapToObj(index -> () -> {
                change(tenant, product, REACHED, 5);
                return null;
            }).toList();
            for (var result : threads.invokeAll(work)) result.get();
        }
        assertThat(summaries()).containsExactly("OPEN 5");
        assertThat(requests(tenant, false)).isOne();
    }

    @Test
    void requiresAuthenticationAndScopes() throws Exception {
        String id = open(tenant, product);
        for (String path : List.of(ALERTS, ALERTS + "/summary", ALERTS + "/" + id)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            assertThat(call(get(path), tenant, "monitoring.read alerts.write", 403).get("code").asText())
                    .isEqualTo("FORBIDDEN");
            call(get(path), tenant, READ, 200);
        }
        mvc.perform(acknowledge(id)).andExpect(status().isUnauthorized());
        call(acknowledge(id), tenant, READ, 403);
        assertThat(summaries()).containsExactly("OPEN 5");
    }

    @Test
    void rejectsInvalidFiltersPaginationAndIds() throws Exception {
        for (var invalid : List.of(List.of("status", "CLOSED"), List.of("productId", "invalid"),
                List.of("limit", "0"), List.of("limit", "101"), List.of("limit", "many"),
                List.of("offset", "-1"), List.of("offset", "10001"))) {
            var error = call(get(ALERTS).param(invalid.get(0), invalid.get(1)), tenant, READ, 400);
            assertThat(error.get("code").asText()).isEqualTo("INVALID_REQUEST");
            assertThat(error.hasNonNull("correlationId")).isTrue();
        }
        call(get(ALERTS + "/invalid"), tenant, READ, 400);
        call(acknowledge("invalid"), tenant, WRITE, 400);
        call(get(ALERTS + "/" + UUID.randomUUID()), tenant, READ, 404);
        call(acknowledge(UUID.randomUUID().toString()), tenant, WRITE, 404);
        call(get(ALERTS).param("limit", "100").param("offset", "10000"), tenant, READ, 200);
    }
}
