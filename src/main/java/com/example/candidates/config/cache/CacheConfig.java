package com.example.candidates.config.cache;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Configures Spring's read cache layer.
 *
 * <p>What is cached (all immutable DTOs/lists safe for every authenticated role):
 * <ul>
 *   <li>{@code skills} &amp; {@code departments}: bounded reference catalogs</li>
 *   <li>{@code candidates}: core {@code CandidateResponse} by ID (active records only)</li>
 *   <li>{@code departmentHistory}: candidate assignment history by candidate ID</li>
 * </ul>
 *
 * <p>What is intentionally NOT cached:
 * <ul>
 *   <li>{@code whereabouts}: role-redacted (HR/ADMIN see full street address; RECRUITER does not)</li>
 *   <li>{@code compensation}: strictly restricted salary data</li>
 *   <li>Dynamic search/filter endpoints: high key cardinality and role-checked filters</li>
 * </ul>
 *
 * <p>Each {@link BoundedTtlCache} is wrapped with transaction-aware commit deferral so cache
 * puts and evictions execute only after the enclosing DB transaction commits (preventing stale
 * entries on rollback). For multi-instance deployments, add {@code spring-boot-starter-data-redis}
 * and set {@code spring.cache.type=redis}; this bean backs off automatically.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String SKILLS_CACHE = "skills";
    public static final String DEPARTMENTS_CACHE = "departments";
    public static final String CANDIDATES_CACHE = "candidates";
    public static final String DEPARTMENT_HISTORY_CACHE = "departmentHistory";

    @Bean
    @ConditionalOnProperty(name = "spring.cache.type", havingValue = "simple", matchIfMissing = true)
    public CacheManager cacheManager(
            @Value("${app.cache.candidates-max-size:5000}") int candidatesMaxSize,
            @Value("${app.cache.candidates-ttl:5m}") Duration candidatesTtl,
            @Value("${app.cache.department-history-max-size:5000}") int departmentHistoryMaxSize,
            @Value("${app.cache.department-history-ttl:10m}") Duration departmentHistoryTtl,
            @Value("${app.cache.catalog-max-size:100}") int catalogMaxSize,
            @Value("${app.cache.catalog-ttl:1h}") Duration catalogTtl
    ) {
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
                txAware(new BoundedTtlCache(SKILLS_CACHE, catalogMaxSize, catalogTtl)),
                txAware(new BoundedTtlCache(DEPARTMENTS_CACHE, catalogMaxSize, catalogTtl)),
                txAware(new BoundedTtlCache(CANDIDATES_CACHE, candidatesMaxSize, candidatesTtl)),
                txAware(new BoundedTtlCache(DEPARTMENT_HISTORY_CACHE, departmentHistoryMaxSize, departmentHistoryTtl))
        ));
        manager.initializeCaches();
        return manager;
    }

    private static Cache txAware(Cache delegate) {
        return new TransactionAwareCache(delegate);
    }

    /**
     * Defers cache writes and evictions until {@code afterCommit} when a Spring transaction is
     * active (equivalent to {@code TransactionAwareCacheManagerProxy} without requiring
     * {@code spring-context-support}).
     */
    private static final class TransactionAwareCache implements Cache {

        private final Cache delegate;

        private TransactionAwareCache(Cache delegate) {
            this.delegate = delegate;
        }

        @Override
        public String getName() {
            return delegate.getName();
        }

        @Override
        public Object getNativeCache() {
            return delegate.getNativeCache();
        }

        @Override
        public ValueWrapper get(Object key) {
            return delegate.get(key);
        }

        @Override
        public <T> T get(Object key, Class<T> type) {
            return delegate.get(key, type);
        }

        @Override
        public <T> T get(Object key, Callable<T> valueLoader) {
            return delegate.get(key, valueLoader);
        }

        @Override
        public void put(Object key, Object value) {
            runAfterCommit(() -> delegate.put(key, value));
        }

        @Override
        public ValueWrapper putIfAbsent(Object key, Object value) {
            return delegate.putIfAbsent(key, value);
        }

        @Override
        public void evict(Object key) {
            runAfterCommit(() -> delegate.evict(key));
        }

        @Override
        public void clear() {
            runAfterCommit(delegate::clear);
        }

        private static void runAfterCommit(Runnable action) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        action.run();
                    }
                });
            } else {
                action.run();
            }
        }
    }
}
