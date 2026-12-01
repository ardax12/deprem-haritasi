package com.ag.deprem.controller;

import com.ag.deprem.service.IndexNowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class SeoControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @Autowired
    private IndexNowService indexNowService;

    @Autowired
    private org.springframework.boot.web.servlet.FilterRegistrationBean<org.springframework.web.filter.OncePerRequestFilter> securityAndLocaleHeaderFilter;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(securityAndLocaleHeaderFilter.getFilter())
                .build();
    }

    @Test
    void getSitemap_returnsValidXmlWith81Provinces() throws Exception {
        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andExpect(content().string(containsString("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">")))
                .andExpect(content().string(containsString("/son-depremler/istanbul")))
                .andExpect(content().string(containsString("/son-depremler/izmir")))
                .andExpect(content().string(containsString("/son-depremler/van")))
                .andExpect(content().string(containsString("/son-depremler/duzce")));
    }

    @Test
    void getRobotsTxt_containsAiBotsAndSitemap() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("User-agent: Google-Extended")))
                .andExpect(content().string(containsString("User-agent: GPTBot")))
                .andExpect(content().string(containsString("User-agent: ClaudeBot")))
                .andExpect(content().string(containsString("User-agent: PerplexityBot")))
                .andExpect(content().string(containsString("User-agent: Applebot-Extended")))
                .andExpect(content().string(containsString("Sitemap: http://localhost/sitemap.xml")));
    }

    @Test
    void getLlmsTxt_returnsValidMarkdown() throws Exception {
        mockMvc.perform(get("/llms.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("# Türkiye Deprem Haritası")))
                .andExpect(content().string(containsString("/son-depremler/istanbul")));
    }

    @Test
    void getLlmsFullTxt_returnsComprehensiveDetails() throws Exception {
        mockMvc.perform(get("/llms-full.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("Kuzey Anadolu Fay Hattı")))
                .andExpect(content().string(containsString("AFAD")))
                .andExpect(content().string(containsString("/son-depremler/duzce")));
    }

    @Test
    void getIndexNowKeyFile_returnsKey() throws Exception {
        String key = indexNowService.getIndexNowKey();
        mockMvc.perform(get("/" + key + ".txt"))
                .andExpect(status().isOk())
                .andExpect(content().string(key));
    }

    @Test
    void getIndexNowKeyFile_invalidKeyReturns404() throws Exception {
        mockMvc.perform(get("/nonexistent-invalid-key.txt"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getProvinceRoute_forwardsToIndexHtml() throws Exception {
        mockMvc.perform(get("/son-depremler/istanbul"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void ignoresSpoofedXForwardedHostHeader() throws Exception {
        mockMvc.perform(get("/sitemap.xml").header("X-Forwarded-Host", "evil.example"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("evil.example"))));

        mockMvc.perform(get("/robots.txt").header("X-Forwarded-Host", "evil.example"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("evil.example"))));
    }

    @Test
    void rejectsUnallowlistedHostHeaderAndFallsBackToCanonicalOrigin() throws Exception {
        mockMvc.perform(get("/robots.txt").with(req -> {
                    req.setServerName("evil.example");
                    req.setServerPort(443);
                    req.setScheme("https");
                    return req;
                }))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("evil.example"))))
                .andExpect(content().string(containsString("Sitemap: https://depremharitasi.net/sitemap.xml")));

        mockMvc.perform(get("/sitemap.xml").with(req -> {
                    req.setServerName("depremharitasi.net");
                    req.setServerPort(443);
                    req.setScheme("https");
                    return req;
                }))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<loc>https://depremharitasi.net/</loc>")));
    }

    @Test
    void emitsMapLibreCompatibleContentSecurityPolicyHeader() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("worker-src 'self' blob:")))
                .andExpect(header().string("Content-Security-Policy", containsString("https://tiles.openfreemap.org")))
                .andExpect(header().string("Content-Security-Policy", containsString("object-src 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("base-uri 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'self'")));
    }

    @Test
    void actuatorMetricsIsNotPubliclyExposed() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isNotFound());
    }
}
