package com.ag.deprem.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IndexNowServiceTest {

    @Test
    void defaultsToPublicSiteWhenBaseUrlIsBlank() {
        assertEquals("https://depremharitasi.net", IndexNowService.resolveBaseUrl(""));
        assertEquals("https://depremharitasi.net", IndexNowService.resolveBaseUrl("  "));
        assertEquals("https://depremharitasi.net", IndexNowService.resolveBaseUrl(null));
    }

    @Test
    void normalizesConfiguredBaseUrl() {
        assertEquals("https://example.com", IndexNowService.resolveBaseUrl(" https://example.com/// "));
    }
}
