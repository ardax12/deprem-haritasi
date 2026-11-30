package com.ag.deprem.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IndexNowServiceTest {

    @Test
    void defaultsToPublicSiteWhenBaseUrlIsBlank() {
        assertEquals("https://depremizleme.com", IndexNowService.resolveBaseUrl(""));
        assertEquals("https://depremizleme.com", IndexNowService.resolveBaseUrl("  "));
        assertEquals("https://depremizleme.com", IndexNowService.resolveBaseUrl(null));
    }

    @Test
    void normalizesConfiguredBaseUrl() {
        assertEquals("https://example.com", IndexNowService.resolveBaseUrl(" https://example.com/// "));
    }
}
