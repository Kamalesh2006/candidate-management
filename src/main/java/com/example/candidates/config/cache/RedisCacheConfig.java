package com.example.candidates.config.cache;

import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.dto.department.DepartmentHistoryResponse;
import com.example.candidates.dto.department.DepartmentResponse;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Configures Redis as the sole distributed read cache layer.
 *
 * <p>What is cached (immutable DTOs/lists safe for every authenticated role):
 * <ul>
 *   <li>{@code skills} &amp; {@code departments}: bounded reference catalogs</li>
 *   <li>{@code candidates}: core {@link CandidateResponse} by ID (active records only)</li>
 *   <li>{@code departmentHistory}: candidate assignment history by candidate ID</li>
 * </ul>
 *
 * <p>What is intentionally NOT cached (enforced via {@code disableCreateOnMissingCache()}):
 * <ul>
 *   <li>{@code whereabouts}: role-redacted (HR/ADMIN see full street address; RECRUITER does not)</li>
 *   <li>{@code compensation}: strictly restricted salary data</li>
 *   <li>Dynamic search/filter endpoints: high key cardinality and role-checked filters</li>
 * </ul>
 *
 * <p>Design highlights:
 * <ul>
 *   <li>Per-cache typed {@link Jackson2JsonRedisSerializer} supports Java {@code record}s ({@code final}),
 *       stores clean JSON with zero {@code @class} metadata, and handles {@code Instant}/{@code LocalDate}.</li>
 *   <li>{@code BatchStrategies.scan(1000)} makes {@code clear()} non-blocking (uses {@code SCAN}, not {@code KEYS}).</li>
 *   <li>{@code transactionAware()} defers cache writes/evictions until {@code afterCommit} (no rollback pollution).</li>
 *   <li>Resilient {@link CacheErrorHandler} falls back to MySQL if Redis is temporarily unreachable.</li>
 * </ul>
 */
@Configuration
@EnableCaching
public class RedisCacheConfig implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheConfig.class);

    public static final String SKILLS_CACHE = "skills";
    public static final String DEPARTMENTS_CACHE = "departments";
    public static final String CANDIDATES_CACHE = "candidates";
    public static final String DEPARTMENT_HISTORY_CACHE = "departmentHistory";

    @Bean
    public RedisCacheManager cacheManager(
            RedisConnectionFactory connectionFactory,
            @Value("${app.cache.key-prefix:candidate-mgmt:}") String keyPrefix,
            @Value("${app.cache.candidates-ttl:5m}") Duration candidatesTtl,
            @Value("${app.cache.department-history-ttl:10m}") Duration departmentHistoryTtl,
            @Value("${app.cache.catalog-ttl:1h}") Duration catalogTtl
    ) {
        ObjectMapper redisMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        JavaType stringListType = redisMapper.getTypeFactory()
                .constructCollectionType(List.class, String.class);
        JavaType departmentListType = redisMapper.getTypeFactory()
                .constructCollectionType(List.class, DepartmentResponse.class);
        JavaType historyListType = redisMapper.getTypeFactory()
                .constructCollectionType(List.class, DepartmentHistoryResponse.class);

        Map<String, RedisCacheConfiguration> cacheConfigs = Map.of(
                SKILLS_CACHE, typedCacheConfig(keyPrefix, catalogTtl, redisMapper, stringListType),
                DEPARTMENTS_CACHE, typedCacheConfig(keyPrefix, catalogTtl, redisMapper, departmentListType),
                CANDIDATES_CACHE, typedCacheConfig(keyPrefix, candidatesTtl, redisMapper, redisMapper.constructType(CandidateResponse.class)),
                DEPARTMENT_HISTORY_CACHE, typedCacheConfig(keyPrefix, departmentHistoryTtl, redisMapper, historyListType)
        );

        RedisCacheWriter cacheWriter = RedisCacheWriter.nonLockingRedisCacheWriter(
                connectionFactory,
                BatchStrategies.scan(1000)
        );

        return RedisCacheManager.builder(cacheWriter)
                .cacheDefaults(baseCacheConfig(keyPrefix, candidatesTtl))
                .withInitialCacheConfigurations(cacheConfigs)
                .disableCreateOnMissingCache()
                .transactionAware()
                .build();
    }

    /**
     * Graceful degradation: if Redis is down or times out, log a warning (no PII/key payloads)
     * and let requests fall back to the primary MySQL database instead of failing with 500.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException ex, Cache cache, Object key) {
                log.warn("REDIS_CACHE_GET_ERROR cache={} reason={}", cacheName(cache), ex.getClass().getSimpleName());
            }

            @Override
            public void handleCachePutError(RuntimeException ex, Cache cache, Object key, Object value) {
                log.warn("REDIS_CACHE_PUT_ERROR cache={} reason={}", cacheName(cache), ex.getClass().getSimpleName());
            }

            @Override
            public void handleCacheEvictError(RuntimeException ex, Cache cache, Object key) {
                log.warn("REDIS_CACHE_EVICT_ERROR cache={} reason={}", cacheName(cache), ex.getClass().getSimpleName());
            }

            @Override
            public void handleCacheClearError(RuntimeException ex, Cache cache) {
                log.warn("REDIS_CACHE_CLEAR_ERROR cache={} reason={}", cacheName(cache), ex.getClass().getSimpleName());
            }

            private String cacheName(Cache cache) {
                return cache != null ? cache.getName() : "unknown";
            }
        };
    }

    private RedisCacheConfiguration baseCacheConfig(String keyPrefix, Duration ttl) {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .disableCachingNullValues()
                .prefixCacheNameWith(keyPrefix)
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()));
    }

    private <T> RedisCacheConfiguration typedCacheConfig(
            String keyPrefix,
            Duration ttl,
            ObjectMapper mapper,
            JavaType javaType
    ) {
        Jackson2JsonRedisSerializer<T> serializer = new Jackson2JsonRedisSerializer<>(mapper, javaType);
        return baseCacheConfig(keyPrefix, ttl)
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(serializer));
    }
}
