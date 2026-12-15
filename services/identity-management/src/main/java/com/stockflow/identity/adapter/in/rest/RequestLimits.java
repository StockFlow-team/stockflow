package com.stockflow.identity.adapter.in.rest;

import com.stockflow.identity.domain.model.Email;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Component
final class RequestLimits {
    private static final int CAPACITY = 4096;
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private final Map<String, Counter> counters = new HashMap<>();
    private long nextSweep = System.nanoTime() + WINDOW;

    void registration(String address) {
        consume("ip:" + address, 30);
    }

    void login(String address, Email email) {
        consume("ip:" + address, 30);
        consume("email:" + email.value(), 5);
    }

    private synchronized void consume(String key, int limit) {
        long now = System.nanoTime();
        if (now - nextSweep >= 0) {
            counters.values().removeIf(counter -> now - counter.started >= WINDOW);
            nextSweep = now + WINDOW;
        }
        Counter counter = counters.get(key);
        if (counter == null || now - counter.started >= WINDOW) {
            if (counter == null && counters.size() >= CAPACITY) throw new TooManyRequests();
            counters.put(key, new Counter(now, 1));
        } else {
            if (counter.count >= limit) throw new TooManyRequests();
            counters.put(key, new Counter(counter.started, counter.count + 1));
        }
    }

    private record Counter(long started, int count) {}
    static final class TooManyRequests extends RuntimeException {}
}
