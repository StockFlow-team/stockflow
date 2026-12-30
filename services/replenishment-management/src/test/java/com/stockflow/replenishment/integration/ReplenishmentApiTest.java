package com.stockflow.replenishment.integration;

import com.stockflow.replenishment.adapter.in.messaging.ProductEventListener;
import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase;
import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase.StockChange;
import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase.ThresholdChange;
import com.stockflow.replenishment.domain.model.ThresholdStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static com.stockflow.replenishment.domain.model.ThresholdStatus.CLEARED;
import static com.stockflow.replenishment.domain.model.ThresholdStatus.REACHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rules and REST behavior with events disabled, as by default. */
class ReplenishmentApiTest extends ReplenishmentTestSupport {
    @Autowired ReplenishmentUseCase service;
    @Autowired ApplicationContext context;

    private void stock(UUID owner, UUID item, String name, long quantity) {
        service.stockChanged(new StockChange(UUID.randomUUID(), owner, item, name, null, quantity));
    }

    private void stock(UUID item, long quantity) {
        stock(tenant, item, null, quantity);
    }

    private void threshold(UUID owner, UUID item, String name, ThresholdStatus status, long quantity, int threshold) {
        service.thresholdChanged(new ThresholdChange(UUID.randomUUID(), owner, item, name, null, status, quantity,
                threshold));
    }

    private void threshold(UUID item, ThresholdStatus status, long quantity) {
        threshold(tenant, item, null, status, quantity, 10);
    }

    private void low(UUID owner, UUID item, long quantity) {
        stock(owner, item, null, quantity);
        threshold(owner, item, null, REACHED, quantity, 10);
    }

    @Test
    void doesNotUseKafkaByDefault() {
        assertThat(context.getBeanNamesForType(ProductEventListener.class)).isEmpty();
    }

    @Test
    void everyOrderOfTheTwoTopicsGivesTheSameFinalResult() throws Exception {
        // The product is renamed meanwhile, and the threshold events repeat the name of their stock event.
        List<Consumer<UUID>> stock = List.of(
                owner -> stock(owner, product, "Old", 20),
                owner -> stock(owner, product, "Old", 5),
                owner -> stock(owner, product, "New", 25),
                owner -> stock(owner, product, "Newest", 4));
        List<Consumer<UUID>> thresholds = List.of(
                owner -> threshold(owner, product, "Old", REACHED, 5, 10),
                owner -> threshold(owner, product, "New", CLEARED, 25, 10),
                owner -> threshold(owner, product, "Newest", REACHED, 4, 12));

        var orders = interleave(stock, thresholds);
        assertThat(orders).hasSize(35);
        for (var order : orders) {
            UUID owner = UUID.randomUUID();
            order.forEach(event -> event.accept(owner));

            var found = summaries(owner);
            assertThat(found.getFirst()).isEqualTo("PENDING 4/20 16");
            assertThat(found.stream().skip(1)).allMatch(summary -> summary.startsWith("CLOSED")).hasSizeLessThan(2);
            var newest = call(get(SUGGESTIONS), owner, READ, 200).get(0);
            assertThat(newest.get("productName").asText()).isEqualTo("Newest");
            assertThat(newest.get("threshold").asInt()).isEqualTo(12);
        }
    }

    private static <T> List<List<T>> interleave(List<T> first, List<T> second) {
        if (first.isEmpty()) return List.of(second);
        if (second.isEmpty()) return List.of(first);
        List<List<T>> orders = new ArrayList<>();
        for (var rest : interleave(first.subList(1, first.size()), second)) orders.add(prepend(first.getFirst(), rest));
        for (var rest : interleave(first, second.subList(1, second.size()))) orders.add(prepend(second.getFirst(), rest));
        return orders;
    }

    private static <T> List<T> prepend(T event, List<T> rest) {
        List<T> all = new ArrayList<>(List.of(event));
        all.addAll(rest);
        return all;
    }

    @Test
    void waitsForTheStockEventThatExplainsTheLowStock() throws Exception {
        stock(product, 20);
        threshold(product, REACHED, 5);
        assertThat(summaries()).isEmpty();
        stock(product, 5);
        assertThat(summaries()).containsExactly("PENDING 5/20 15");
    }

    @Test
    void aRecoveryBeforeALateLowStockEventOpensNothing() throws Exception {
        for (int quantity : List.of(20, 5, 25)) stock(product, quantity);
        threshold(product, REACHED, 5);
        threshold(product, CLEARED, 25);
        stock(product, 24);
        assertThat(summaries()).isEmpty();
    }

    @Test
    void aPendingSuggestionFollowsTheStock() throws Exception {
        low(tenant, product, 5);
        var opened = ok(get(SUGGESTIONS)).get(0);
        stock(product, 3);
        assertThat(summaries()).containsExactly("PENDING 3/20 17");
        var changed = ok(get(SUGGESTIONS)).get(0);
        assertThat(changed.get("id")).isEqualTo(opened.get("id"));
        assertThat(changed.get("createdAt")).isEqualTo(opened.get("createdAt"));
        assertThat(changed.get("updatedAt")).isNotEqualTo(opened.get("updatedAt"));

        stock(product, 3);
        assertThat(ok(get(SUGGESTIONS)).get(0)).isEqualTo(changed);
    }

    @Test
    void targetsRecalculateOnlyThePendingSuggestionsThatUseThem() throws Exception {
        UUID own = UUID.randomUUID();
        UUID decided = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        ok(save(TARGETS + "/" + own, 50));
        low(tenant, decided, 5);
        ok(accept(newestId()));
        low(tenant, own, 5);
        low(tenant, product, 5);
        low(other, product, 5);
        assertThat(summaries()).containsExactly("PENDING 5/20 15", "PENDING 5/50 45", "ACCEPTED 5/20 15");

        assertThat(ok(save(SETTINGS, 30)).get("targetStock").asInt()).isEqualTo(30);
        assertThat(summaries()).containsExactly("PENDING 5/30 25", "PENDING 5/50 45", "ACCEPTED 5/20 15");
        assertThat(summaries(other)).containsExactly("PENDING 5/20 15");

        ok(save(TARGETS + "/" + product, 40));
        assertThat(summaries().getFirst()).isEqualTo("PENDING 5/40 35");
        call(delete(TARGETS + "/" + product), tenant, WRITE, 204);
        call(delete(TARGETS + "/" + own), tenant, WRITE, 204);
        assertThat(summaries()).containsExactly("PENDING 5/30 25", "PENDING 5/30 25", "ACCEPTED 5/20 15");

        // The target never leaves a product in low stock.
        ok(save(SETTINGS, 1));
        assertThat(summaries()).containsExactly("PENDING 5/11 6", "PENDING 5/11 6", "ACCEPTED 5/20 15");
    }

    @Test
    void recoveryClosesAPendingSuggestionAndKeepsDecidedOnes() throws Exception {
        UUID accepted = UUID.randomUUID();
        UUID dismissed = UUID.randomUUID();
        low(tenant, accepted, 1);
        ok(accept(newestId()));
        low(tenant, dismissed, 2);
        ok(dismiss(newestId()));
        low(tenant, product, 3);
        var decided = List.of(ok(get(SUGGESTIONS)).get(1), ok(get(SUGGESTIONS)).get(2));

        for (UUID item : List.of(accepted, dismissed, product)) {
            stock(item, 30);
            threshold(item, CLEARED, 30);
        }
        var all = ok(get(SUGGESTIONS));
        assertThat(all.get(0).get("status").asText()).isEqualTo("CLOSED");
        assertThat(all.get(0).hasNonNull("closedAt")).isTrue();
        assertThat(all.get(0).get("decidedAt").isNull()).isTrue();
        assertThat(List.of(all.get(1), all.get(2))).isEqualTo(decided);
    }

    @Test
    void aDecisionHoldsUntilTheNextLowStockPeriod() throws Exception {
        for (boolean accepted : new boolean[]{true, false}) {
            UUID item = UUID.randomUUID();
            low(tenant, item, 5);
            String id = newestId();
            ok(accepted ? accept(id) : dismiss(id));
            stock(item, 2);
            stock(item, 12);
            stock(item, 4);
            ok(save(TARGETS + "/" + item, 40));
            assertThat(ok(get(SUGGESTIONS).param("productId", item.toString())).size()).isOne();

            threshold(item, CLEARED, 30);
            stock(item, 30);
            low(tenant, item, 6);
            var found = ok(get(SUGGESTIONS).param("productId", item.toString()));
            assertThat(found.findValuesAsText("status")).containsExactly("PENDING", accepted ? "ACCEPTED" : "DISMISSED");
            assertThat(found.findValuesAsText("suggestedUnits")).containsExactly("34", "15");
        }
    }

    @Test
    void recordsADecisionOnce() throws Exception {
        low(tenant, product, 5);
        String id = newestId();
        var accepted = ok(accept(id));
        assertThat(accepted.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(accepted.get("decidedBy").asText()).isEqualTo(USER);
        assertThat(accepted.hasNonNull("decidedAt")).isTrue();
        assertThat(accepted.get("closedAt").isNull()).isTrue();
        Set<String> fields = new TreeSet<>();
        accepted.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("closedAt", "createdAt", "decidedAt", "decidedBy", "id", "productId",
                "productName", "productSku", "quantity", "status", "suggestedUnits", "targetStock", "threshold",
                "updatedAt");

        assertThat(ok(accept(id))).isEqualTo(accepted);
        assertThat(call(dismiss(id), tenant, WRITE, 409).get("code").asText()).isEqualTo("SUGGESTION_FINISHED");
        assertThat(ok(get(SUGGESTIONS + "/" + id))).isEqualTo(accepted);

        UUID second = UUID.randomUUID();
        low(tenant, second, 5);
        var dismissed = ok(dismiss(newestId()));
        assertThat(ok(dismiss(dismissed.get("id").asText()))).isEqualTo(dismissed);
        call(accept(dismissed.get("id").asText()), tenant, WRITE, 409);

        UUID third = UUID.randomUUID();
        low(tenant, third, 5);
        threshold(third, CLEARED, 30);
        String closed = newestId();
        call(accept(closed), tenant, WRITE, 409);
        call(dismiss(closed), tenant, WRITE, 409);
    }

    @Test
    void concurrentWorkOfOneProductNeverOverlaps() throws Exception {
        low(tenant, product, 5);
        String id = newestId();
        try (var threads = Executors.newFixedThreadPool(8)) {
            List<Callable<Integer>> work = IntStream.range(0, 24)
                    .<Callable<Integer>>mapToObj(index -> () -> switch (index % 3) {
                case 0 -> statusOf(accept(id));
                case 1 -> statusOf(dismiss(id));
                default -> {
                    stock(product, index % 10);
                    yield 0;
                }
            }).toList();
            List<Integer> results = new ArrayList<>();
            for (var result : threads.invokeAll(work)) results.add(result.get());
            assertThat(results).filteredOn(result -> result == 200).hasSize(8);
            assertThat(results).filteredOn(result -> result == 409).hasSize(8);
        }
        assertThat(ok(get(SUGGESTIONS)).size()).isOne();
    }

    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(jwt().jwt(builder -> builder.subject(USER)
                        .claim("tenant_id", tenant.toString()).claim("scope", WRITE))))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void theDatabaseAllowsOnePendingSuggestionPerProduct() {
        low(tenant, product, 5);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO suggestions (id, tenant_id, product_id, status, quantity, threshold, target_stock,
                                         suggested_units, created_at, updated_at)
                VALUES (gen_random_uuid(), :tenant, :product, 'PENDING', 5, 10, 20, 15, now(), now())
                """).param("tenant", tenant).param("product", product).update())
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void listsNewestFirstWithFiltersAndPages() throws Exception {
        UUID second = UUID.randomUUID();
        low(tenant, product, 1);
        threshold(product, CLEARED, 30);
        low(tenant, product, 2);
        low(tenant, second, 3);
        ok(accept(newestId()));

        var all = ok(get(SUGGESTIONS));
        assertThat(all.findValuesAsText("quantity")).containsExactly("3", "2", "1");
        assertThat(ok(get(SUGGESTIONS).param("status", "PENDING")).findValuesAsText("quantity")).containsExactly("2");
        assertThat(ok(get(SUGGESTIONS).param("productId", product.toString())).findValuesAsText("quantity"))
                .containsExactly("2", "1");
        assertThat(ok(get(SUGGESTIONS).param("productId", product.toString()).param("status", "CLOSED"))
                .findValuesAsText("quantity")).containsExactly("1");
        var page = ok(get(SUGGESTIONS).param("limit", "1").param("offset", "1"));
        assertThat(page.size()).isOne();
        assertThat(page.get(0)).isEqualTo(all.get(1));
        assertThat(ok(get(SUGGESTIONS + "/" + all.get(1).get("id").asText()))).isEqualTo(all.get(1));

        ok(save(TARGETS + "/" + product, 7));
        ok(save(TARGETS + "/" + second, 8));
        var targets = ok(get(TARGETS));
        assertThat(targets.findValuesAsText("productId")).isSorted()
                .containsExactlyInAnyOrder(product.toString(), second.toString());
        assertThat(ok(get(TARGETS).param("limit", "1").param("offset", "1")).get(0)).isEqualTo(targets.get(1));
        call(delete(TARGETS + "/" + second), tenant, WRITE, 204);
        call(delete(TARGETS + "/" + second), tenant, WRITE, 204);
        assertThat(ok(get(TARGETS)).findValuesAsText("targetStock")).containsExactly("7");
    }

    @Test
    void isolatesTenants() throws Exception {
        UUID other = UUID.randomUUID();
        low(tenant, product, 5);
        String id = newestId();
        ok(save(SETTINGS, 70));
        ok(save(TARGETS + "/" + product, 80));

        assertThat(call(get(SETTINGS), other, READ, 200).get("targetStock").asInt()).isEqualTo(20);
        assertThat(call(get(TARGETS), other, READ, 200).size()).isZero();
        assertThat(call(get(SUGGESTIONS), other, READ, 200).size()).isZero();
        assertThat(call(get(SUGGESTIONS + "/" + id), other, READ, 404).get("code").asText())
                .isEqualTo("SUGGESTION_NOT_FOUND");
        call(accept(id), other, WRITE, 404);
        call(dismiss(id), other, WRITE, 404);
        call(delete(TARGETS + "/" + product), other, WRITE, 204);
        call(save(SETTINGS, 1), other, WRITE, 200);

        // Another tenant can have the same product ID, and its events affect only itself.
        low(other, product, 2);
        threshold(other, product, null, CLEARED, 30, 10);
        assertThat(summaries()).containsExactly("PENDING 5/80 75");
    }

    @Test
    void requiresAuthenticationAndScopes() throws Exception {
        low(tenant, product, 5);
        String id = newestId();
        String target = TARGETS + "/" + product;
        for (String path : List.of(SETTINGS, TARGETS, SUGGESTIONS, SUGGESTIONS + "/" + id)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            assertThat(call(get(path), tenant, "monitoring.read replenishment.write", 403).get("code").asText())
                    .isEqualTo("FORBIDDEN");
            call(get(path), tenant, READ, 200);
        }
        for (var request : List.of(save(SETTINGS, 1), save(target, 1), delete(target), accept(id), dismiss(id))) {
            mvc.perform(request).andExpect(status().isUnauthorized());
        }
        for (var request : List.of(save(SETTINGS, 1), save(target, 1), delete(target), accept(id), dismiss(id))) {
            call(request, tenant, READ, 403);
        }
        call(post(SUGGESTIONS), tenant, WRITE, 403);
        assertThat(summaries()).containsExactly("PENDING 5/20 15");
    }

    @Test
    void rejectsInvalidTargetsFiltersPaginationAndIds() throws Exception {
        for (String path : List.of(SETTINGS, TARGETS + "/" + product)) {
            for (Object invalid : List.of(0, -1, 1_000_000_001, "1.5", "null", "\"many\"", "99999999999")) {
                var error = call(save(path, invalid), tenant, WRITE, 400);
                assertThat(error.get("code").asText()).isEqualTo("INVALID_REQUEST");
                assertThat(error.hasNonNull("correlationId")).isTrue();
            }
            call(put(path).contentType("application/json").content("{\"targetStock\":1,\"tenantId\":\"x\"}"),
                    tenant, WRITE, 400);
            ok(save(path, 1));
            ok(save(path, 1_000_000_000));
        }
        for (String path : List.of(TARGETS, SUGGESTIONS)) {
            for (var invalid : List.of(List.of("limit", "0"), List.of("limit", "101"), List.of("limit", "many"),
                    List.of("offset", "-1"), List.of("offset", "10001"))) {
                call(get(path).param(invalid.get(0), invalid.get(1)), tenant, READ, 400);
            }
            call(get(path).param("limit", "100").param("offset", "10000"), tenant, READ, 200);
        }
        call(get(SUGGESTIONS).param("status", "OPEN"), tenant, READ, 400);
        call(get(SUGGESTIONS).param("productId", "invalid"), tenant, READ, 400);
        call(save(TARGETS + "/invalid", 1), tenant, WRITE, 400);
        call(get(SUGGESTIONS + "/invalid"), tenant, READ, 400);
        call(accept("invalid"), tenant, WRITE, 400);
        String unknown = UUID.randomUUID().toString();
        call(get(SUGGESTIONS + "/" + unknown), tenant, READ, 404);
        call(accept(unknown), tenant, WRITE, 404);
        call(dismiss(unknown), tenant, WRITE, 404);
    }
}
