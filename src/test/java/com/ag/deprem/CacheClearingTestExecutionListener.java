package com.ag.deprem;

import com.ag.deprem.config.AdminApiKeyInterceptor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * Prevents shared Caffeine cache entries and in-memory admin rate-limit buckets
 * from leaking across @SpringBootTest methods (especially after @Transactional rollbacks).
 */
public class CacheClearingTestExecutionListener extends AbstractTestExecutionListener {

    @Override
    public int getOrder() {
        // Run outside TransactionalTestExecutionListener so cleanup executes after transaction rollback.
        return 3500;
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        clearSharedState(testContext);
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        clearSharedState(testContext);
    }

    private void clearSharedState(TestContext testContext) {
        if (!testContext.hasApplicationContext()) {
            return;
        }
        ApplicationContext ctx = testContext.getApplicationContext();
        for (CacheManager cacheManager : ctx.getBeansOfType(CacheManager.class).values()) {
            for (String cacheName : cacheManager.getCacheNames()) {
                Cache cache = cacheManager.getCache(cacheName);
                if (cache != null) {
                    cache.clear();
                }
            }
        }
        for (AdminApiKeyInterceptor interceptor : ctx.getBeansOfType(AdminApiKeyInterceptor.class).values()) {
            interceptor.resetRateLimiter();
        }
    }
}
