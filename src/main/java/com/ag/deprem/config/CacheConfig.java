package com.ag.deprem.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;

@Configuration
@EnableCaching
public class CacheConfig {

    public static final String CACHE_EARTHQUAKES_LIST = "earthquakesList";
    public static final String CACHE_EARTHQUAKE_DETAIL = "earthquakeDetail";
    public static final String CACHE_SYSTEM_STATUS = "systemStatus";
    public static final String CACHE_FELT_SUMMARY = "feltSummary";

    @Bean
    public CacheManager cacheManager() {
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
                buildCache(CACHE_EARTHQUAKES_LIST, 500, Duration.ofSeconds(60)),
                buildCache(CACHE_EARTHQUAKE_DETAIL, 500, Duration.ofSeconds(60)),
                buildCache(CACHE_SYSTEM_STATUS, 4, Duration.ofSeconds(30)),
                buildCache(CACHE_FELT_SUMMARY, 500, Duration.ofSeconds(20))
        ));
        return manager;
    }

    private CaffeineCache buildCache(String name, long maxSize, Duration ttl) {
        return new CaffeineCache(
                name,
                Caffeine.newBuilder()
                        .maximumSize(maxSize)
                        .expireAfterWrite(ttl)
                        .recordStats()
                        .build()
        );
    }
}
