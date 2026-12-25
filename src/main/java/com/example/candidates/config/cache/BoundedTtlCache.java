package com.example.candidates.config.cache;

import org.springframework.cache.Cache;
import org.springframework.cache.support.SimpleValueWrapper;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Lightweight, zero-dependency, thread-safe in-memory {@link Cache} with bounded LRU eviction
 * and monotonic TTL expiry.
 *
 * <p>Prevents unbounded heap growth that Spring's default {@code ConcurrentMapCache} suffers from
 * when caching entity reads by ID. Null values are intentionally not cached.
 */
public class BoundedTtlCache implements Cache {

    private final String name;
    private final int maxSize;
    private final long ttlNanos;
    private final Map<Object, CacheEntry> store;

    public BoundedTtlCache(String name, int maxSize, Duration ttl) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Cache name must not be blank.");
        }
        if (maxSize < 1) {
            throw new IllegalArgumentException("Cache maxSize must be at least 1.");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("Cache ttl must be positive.");
        }
        this.name = name;
        this.maxSize = maxSize;
        this.ttlNanos = ttl.toNanos();
        // Access-order LinkedHashMap gives O(1) LRU eviction when capacity is reached.
        this.store = new LinkedHashMap<>(Math.min(maxSize, 64), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Object, CacheEntry> eldest) {
                return size() > BoundedTtlCache.this.maxSize;
            }
        };
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getNativeCache() {
        return this;
    }

    @Override
    public synchronized ValueWrapper get(Object key) {
        CacheEntry entry = getUnexpiredEntry(key);
        return entry != null ? new SimpleValueWrapper(entry.value()) : null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized <T> T get(Object key, Class<T> type) {
        CacheEntry entry = getUnexpiredEntry(key);
        if (entry == null) {
            return null;
        }
        Object value = entry.value();
        if (type != null && !type.isInstance(value)) {
            throw new IllegalStateException(
                    "Cached value is not of required type [" + type.getName() + "]: " + value.getClass().getName()
            );
        }
        return (T) value;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(Object key, Callable<T> valueLoader) {
        ValueWrapper cached = get(key);
        if (cached != null) {
            return (T) cached.get();
        }
        // Compute outside the monitor so slow DB lookups never block unrelated cache reads.
        T loaded;
        try {
            loaded = valueLoader.call();
        } catch (Exception ex) {
            throw new ValueRetrievalException(key, valueLoader, ex);
        }
        if (loaded != null) {
            put(key, loaded);
        }
        return loaded;
    }

    @Override
    public synchronized void put(Object key, Object value) {
        if (value == null) {
            store.remove(key);
            return;
        }
        purgeExpiredIfFull();
        store.put(key, new CacheEntry(value, System.nanoTime() + ttlNanos));
    }

    @Override
    public synchronized ValueWrapper putIfAbsent(Object key, Object value) {
        CacheEntry existing = getUnexpiredEntry(key);
        if (existing != null) {
            return new SimpleValueWrapper(existing.value());
        }
        if (value != null) {
            purgeExpiredIfFull();
            store.put(key, new CacheEntry(value, System.nanoTime() + ttlNanos));
        }
        return null;
    }

    @Override
    public synchronized void evict(Object key) {
        store.remove(key);
    }

    @Override
    public synchronized void clear() {
        store.clear();
    }

    synchronized int size() {
        return store.size();
    }

    private CacheEntry getUnexpiredEntry(Object key) {
        CacheEntry entry = store.get(key);
        if (entry == null) {
            return null;
        }
        if (isExpired(entry, System.nanoTime())) {
            store.remove(key);
            return null;
        }
        return entry;
    }

    private void purgeExpiredIfFull() {
        if (store.size() < maxSize) {
            return;
        }
        long now = System.nanoTime();
        Iterator<Map.Entry<Object, CacheEntry>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            if (isExpired(it.next().getValue(), now)) {
                it.remove();
            }
        }
    }

    private static boolean isExpired(CacheEntry entry, long nowNanos) {
        // Subtraction form handles System.nanoTime() wrap-around safely.
        return nowNanos - entry.expiresAtNanos() >= 0L;
    }

    private record CacheEntry(Object value, long expiresAtNanos) {
    }
}
