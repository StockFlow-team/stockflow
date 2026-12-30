package com.stockflow.monitoring.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.stockflow.monitoring.adapter.in.messaging.StockEventListener;
import com.stockflow.monitoring.adapter.out.messaging.OutboxEventPublisher;
import com.stockflow.monitoring.application.port.in.MonitoringUseCase;
import com.stockflow.monitoring.application.port.in.MonitoringUseCase.StockChange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST behavior with events disabled, as by default. Crossings are read from the outbox. */
class MonitoringApiTest extends MonitoringTestSupport {
    @Autowired MonitoringUseCase service;
    @Autowired ApplicationContext context;

    private void stock(UUID owner, UUID item, long quantity) {
        stock(owner, item, null, null, quantity);
    }

    private void stock(UUID owner, UUID item, String name, String sku, long quantity) {
        service.stockChanged(new StockChange(UUID.randomUUID(), owner, UUID.randomUUID(), item, name, sku, quantity));
    }

    private List<JsonNode> outbox(UUID owner) {
        return jdbc.sql("SELECT payload FROM outbox_events WHERE tenant_id = :tenant ORDER BY id")
                .param("tenant", owner)
                .query((row, index) -> read(row.getString("payload"))).list();
    }

    private JsonNode read(String text) {
        try {
            return json.readTree(text);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    // For example "REACHED 5/10".
    private List<String> crossings(UUID owner) {
        return outbox(owner).stream().map(event -> event.get("payload"))
                .map(p -> p.get("status").asText() + " " + p.get("quantity") + "/" + p.get("threshold")).toList();
    }

    @Test
    void doesNotUseKafkaByDefault() {
        assertThat(context.getBeanNamesForType(StockEventListener.class)).isEmpty();
        assertThat(context.getBeanNamesForType(OutboxEventPublisher.class)).isEmpty();
    }

    @Test
    void aRuleChangeAnnouncesTheLastKnownNameAndSku() throws Exception {
        stock(tenant, product, "Old name", "SKU-1", 20);
        stock(tenant, product, "New name", null, 20);
        // Events from before STF-45 carry neither.
        stock(tenant, product, 20);
        ok(save(RULES + "/" + product, 30));
        ok(save(RULES + "/" + product, 5));

        assertThat(outbox(tenant)).hasSize(2).allSatisfy(event -> {
            assertThat(event.at("/payload/productName").asText()).isEqualTo("New name");
            assertThat(event.at("/payload/productSku").asText()).isEqualTo("SKU-1");
        });
    }

    @Test
    void changingTheDefaultReevaluatesOnlyProductsWithoutARule() throws Exception {
        UUID second = UUID.randomUUID();
        UUID ruled = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        ok(save(RULES + "/" + ruled, 2));
        for (UUID item : List.of(product, second, ruled)) stock(tenant, item, 20);
        stock(other, product, 20);

        assertThat(ok(save(SETTINGS, 20)).get("lowStockThreshold").asInt()).isEqualTo(20);

        var events = outbox(tenant);
        assertThat(crossings(tenant)).containsExactly("REACHED 20/20", "REACHED 20/20");
        assertThat(events).extracting(event -> event.at("/payload/productId").asText())
                .containsExactlyInAnyOrder(product.toString(), second.toString());
        assertThat(events.get(0).get("correlationId")).isEqualTo(events.get(1).get("correlationId"));
        assertThat(events.get(0).get("eventId")).isNotEqualTo(events.get(1).get("eventId"));
        assertThat(outbox(other)).isEmpty();

        ok(save(SETTINGS, 20));
        assertThat(outbox(tenant)).hasSize(2);

        ok(save(SETTINGS, 19));
        assertThat(crossings(tenant)).endsWith("CLEARED 20/19", "CLEARED 20/19").hasSize(4);
        assertThat(outbox(tenant).get(2).get("correlationId")).isNotEqualTo(events.get(0).get("correlationId"));
    }

    @Test
    void savingAndDeletingARuleReevaluatesItsProduct() throws Exception {
        String rule = RULES + "/" + product;
        UUID untouched = UUID.randomUUID();
        stock(tenant, product, 5);
        stock(tenant, untouched, 5);
        assertThat(crossings(tenant)).containsExactly("REACHED 5/10", "REACHED 5/10");

        var saved = ok(save(rule, 3));
        assertThat(saved.get("productId").asText()).isEqualTo(product.toString());
        assertThat(saved.get("lowStockThreshold").asInt()).isEqualTo(3);
        assertThat(crossings(tenant)).hasSize(3).endsWith("CLEARED 5/3");
        ok(save(rule, 3));
        assertThat(crossings(tenant)).hasSize(3);

        ok(save(rule, 5));
        assertThat(crossings(tenant)).hasSize(4).endsWith("REACHED 5/5");
        ok(save(rule, 3));

        call(delete(rule), tenant, WRITE, 204);
        assertThat(crossings(tenant)).hasSize(6).endsWith("REACHED 5/10");
        call(delete(rule), tenant, WRITE, 204);
        assertThat(crossings(tenant)).hasSize(6);
        assertThat(ok(get(RULES)).size()).isZero();
    }

    @Test
    void aRuleCanPrecedeItsProduct() throws Exception {
        ok(save(RULES + "/" + product, 50));
        assertThat(ok(get(PRODUCTS)).size()).isZero();
        assertThat(outbox(tenant)).isEmpty();
        stock(tenant, product, 40);
        assertThat(crossings(tenant)).containsExactly("REACHED 40/50");
    }

    @Test
    void listsProductsWithTheirEffectiveThreshold() throws Exception {
        UUID low = UUID.randomUUID();
        UUID ruled = UUID.randomUUID();
        stock(tenant, product, 20);
        stock(tenant, low, 10);
        stock(tenant, ruled, 5);
        ok(save(RULES + "/" + ruled, 3));

        var all = ok(get(PRODUCTS));
        assertThat(all.findValuesAsText("productId")).isSorted()
                .containsExactlyInAnyOrder(product.toString(), low.toString(), ruled.toString());
        Set<String> fields = new TreeSet<>();
        all.get(0).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("lowStock", "lowStockThreshold", "productId", "quantity", "updatedAt");

        var lowOnly = ok(get(PRODUCTS).param("lowStock", "true"));
        assertThat(lowOnly.findValuesAsText("productId")).containsExactly(low.toString());
        assertThat(lowOnly.get(0).get("quantity").asInt()).isEqualTo(10);
        assertThat(ok(get(PRODUCTS).param("lowStock", "false")).size()).isEqualTo(2);
        for (var item : all) {
            int expected = item.get("productId").asText().equals(ruled.toString()) ? 3 : 10;
            assertThat(item.get("lowStockThreshold").asInt()).isEqualTo(expected);
        }

        assertThat(ok(get(PRODUCTS).param("limit", "2")).size()).isEqualTo(2);
        assertThat(ok(get(PRODUCTS).param("limit", "2").param("offset", "2")).get(0)).isEqualTo(all.get(2));
        assertThat(ok(get(RULES).param("limit", "1")).get(0).get("productId").asText()).isEqualTo(ruled.toString());
        assertThat(ok(get(RULES).param("offset", "1")).size()).isZero();
    }

    @Test
    void isolatesTenants() throws Exception {
        UUID other = UUID.randomUUID();
        stock(tenant, product, 5);
        ok(save(SETTINGS, 7));
        ok(save(RULES + "/" + product, 8));

        assertThat(call(get(SETTINGS), other, READ, 200).get("lowStockThreshold").asInt()).isEqualTo(10);
        assertThat(call(get(RULES), other, READ, 200).size()).isZero();
        assertThat(call(get(PRODUCTS), other, READ, 200).size()).isZero();

        call(delete(RULES + "/" + product), other, WRITE, 204);
        call(save(SETTINGS, 1), other, WRITE, 200);
        assertThat(ok(get(RULES)).size()).isOne();
        assertThat(ok(get(SETTINGS)).get("lowStockThreshold").asInt()).isEqualTo(7);
        assertThat(ok(get(PRODUCTS)).get(0).get("lowStockThreshold").asInt()).isEqualTo(8);
    }

    @Test
    void requiresAuthenticationAndScopes() throws Exception {
        String rule = RULES + "/" + product;
        for (String path : List.of(SETTINGS, RULES, PRODUCTS)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            call(get(path), tenant, "inventory.read monitoring.write", 403);
            call(get(path), tenant, READ, 200);
        }
        for (var request : List.of(save(SETTINGS, 1), save(rule, 1), delete(rule))) {
            mvc.perform(request).andExpect(status().isUnauthorized());
        }
        for (var request : List.of(save(SETTINGS, 1), save(rule, 1), delete(rule))) {
            assertThat(call(request, tenant, READ, 403).get("code").asText()).isEqualTo("FORBIDDEN");
        }
    }

    @Test
    void rejectsInvalidThresholdsAndPagination() throws Exception {
        for (String path : List.of(SETTINGS, RULES + "/" + product)) {
            for (Object invalid : List.of(-1, 1_000_000_001, "1.5", "null", "\"many\"", "99999999999")) {
                var error = call(save(path, invalid), tenant, WRITE, 400);
                assertThat(error.get("code").asText()).isEqualTo("INVALID_REQUEST");
                assertThat(error.hasNonNull("correlationId")).isTrue();
            }
            call(put(path).contentType("application/json").content("{\"lowStockThreshold\":1,\"tenantId\":\"x\"}"),
                    tenant, WRITE, 400);
            ok(save(path, 0));
            ok(save(path, 1_000_000_000));
        }
        call(save(RULES + "/invalid", 1), tenant, WRITE, 400);
        for (String path : List.of(RULES, PRODUCTS)) {
            call(get(path).param("limit", "0"), tenant, READ, 400);
            call(get(path).param("limit", "101"), tenant, READ, 400);
            call(get(path).param("offset", "-1"), tenant, READ, 400);
        }
        call(get(PRODUCTS).param("lowStock", "maybe"), tenant, READ, 400);
    }
}
