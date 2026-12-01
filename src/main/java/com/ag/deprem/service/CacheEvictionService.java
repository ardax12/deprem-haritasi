package com.ag.deprem.service;

import com.ag.deprem.config.CacheConfig;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;

@Service
public class CacheEvictionService {

    private final CacheManager cacheManager;

    public CacheEvictionService(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    public void evictAllEarthquakeCaches() {
        clearCache(CacheConfig.CACHE_EARTHQUAKES_LIST);
        clearCache(CacheConfig.CACHE_EARTHQUAKE_DETAIL);
        clearCache(CacheConfig.CACHE_SYSTEM_STATUS);
        clearCache(CacheConfig.CACHE_FELT_SUMMARY);
    }

    public void evictStatusCache() {
        clearCache(CacheConfig.CACHE_SYSTEM_STATUS);
    }

    public void evictFeltSummary(String clusterKey) {
        if (clusterKey == null || clusterKey.isBlank()) {
            return;
        }
        Cache cache = cacheManager.getCache(CacheConfig.CACHE_FELT_SUMMARY);
        if (cache != null) {
            cache.evict(clusterKey);
        }
    }

    private void clearCache(String cacheName) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.clear();
        }
    }
}
