package com.example.candidates.config.cache;

import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoundedTtlCacheTest {

    @Test
    void cachesValuesAndEvictsLeastRecentlyUsedWhenCapacityExceeded() {
        BoundedTtlCache cache = new BoundedTtlCache("candidates", 2, Duration.ofMinutes(5));
        cache.put(1L, "first");
        cache.put(2L, "second");

        // Touch key 1 so key 2 becomes the least recently used entry.
        assertThat(cache.get(1L, String.class)).isEqualTo("first");

        cache.put(3L, "third");

        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get(1L, String.class)).isEqualTo("first");
        assertThat(cache.get(2L)).isNull();
        assertThat(cache.get(3L, String.class)).isEqualTo("third");
    }

    @Test
    void expiresEntriesAfterTtl() throws InterruptedException {
        BoundedTtlCache cache = new BoundedTtlCache("candidates", 10, Duration.ofMillis(40));
        cache.put(1L, "fresh");
        assertThat(cache.get(1L, String.class)).isEqualTo("fresh");

        Thread.sleep(70);

        assertThat(cache.get(1L)).isNull();
        assertThat(cache.size()).isZero();
    }

    @Test
    void putIfAbsentRespectsUnexpiredEntriesAndReplacesExpiredOnes() throws InterruptedException {
        BoundedTtlCache cache = new BoundedTtlCache("skills", 10, Duration.ofMillis(40));

        assertThat(cache.putIfAbsent("a", "v1")).isNull();
        Cache.ValueWrapper existing = cache.putIfAbsent("a", "v2");
        assertThat(existing).isNotNull();
        assertThat(existing.get()).isEqualTo("v1");

        Thread.sleep(70);

        assertThat(cache.putIfAbsent("a", "v3")).isNull();
        assertThat(cache.get("a", String.class)).isEqualTo("v3");
    }

    @Test
    void valueLoaderRunsOnceOnCacheHitAndPropagatesExceptions() {
        BoundedTtlCache cache = new BoundedTtlCache("departments", 10, Duration.ofMinutes(5));
        AtomicInteger calls = new AtomicInteger();

        String first = cache.get("dept", () -> "eng-" + calls.incrementAndGet());
        String second = cache.get("dept", () -> "eng-" + calls.incrementAndGet());

        assertThat(first).isEqualTo("eng-1");
        assertThat(second).isEqualTo("eng-1");
        assertThat(calls.get()).isEqualTo(1);

        assertThatThrownBy(() -> cache.get("boom", () -> {
            throw new IllegalStateException("db down");
        }))
                .isInstanceOf(Cache.ValueRetrievalException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(cache.get("boom")).isNull();
    }

    @Test
    void ignoresNullValuesAndSupportsEvictAndClear() {
        BoundedTtlCache cache = new BoundedTtlCache("candidates", 5, Duration.ofMinutes(5));
        cache.put(1L, "one");
        cache.put(2L, "two");
        cache.put(1L, null);

        assertThat(cache.get(1L)).isNull();
        assertThat(cache.get(2L, String.class)).isEqualTo("two");

        cache.evict(2L);
        assertThat(cache.get(2L)).isNull();

        cache.put(3L, "three");
        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    void rejectsInvalidConstructorArguments() {
        assertThatThrownBy(() -> new BoundedTtlCache(" ", 5, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BoundedTtlCache("x", 0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BoundedTtlCache("x", 5, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
