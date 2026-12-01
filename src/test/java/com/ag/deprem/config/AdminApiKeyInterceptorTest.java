package com.ag.deprem.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiKeyInterceptorTest {

    private static final String STRONG_KEY = "0123456789abcdef0123456789abcdef";

    @Test
    void blankConfiguredKeyFailsClosedWithServiceUnavailable() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor("   ");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        request.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, STRONG_KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertFalse(allowed);
        assertEquals(503, response.getStatus());
        assertTrue(response.getContentType() != null
                && response.getContentType().startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        assertEquals("UTF-8", response.getCharacterEncoding());
        assertTrue(response.getContentAsString().contains("urn:deprem:auth-error"));
    }

    @Test
    void shortConfiguredKeyFailsClosedWithServiceUnavailable() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor("short-key-under-32-chars");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        request.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "short-key-under-32-chars");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertFalse(allowed);
        assertEquals(503, response.getStatus());
        assertTrue(response.getContentAsString().contains("32"));
    }

    @Test
    void missingOrWrongHeaderReturnsUnauthorized() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor(STRONG_KEY);

        MockHttpServletRequest missingReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(missingReq, missingRes, new Object()));
        assertEquals(401, missingRes.getStatus());

        MockHttpServletRequest wrongReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        wrongReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "wrong-key-value-of-sufficient-length");
        MockHttpServletResponse wrongRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(wrongReq, wrongRes, new Object()));
        assertEquals(401, wrongRes.getStatus());
    }

    @Test
    void matchingHeaderAllowsRequestAndOptionsBypassesAuth() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor(STRONG_KEY);

        MockHttpServletRequest validReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        validReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "  " + STRONG_KEY + "  ");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(validReq, validRes, new Object()));

        AdminApiKeyInterceptor unconfigured = new AdminApiKeyInterceptor("");
        MockHttpServletRequest optionsReq = new MockHttpServletRequest("OPTIONS", "/api/v1/archive/export");
        MockHttpServletResponse optionsRes = new MockHttpServletResponse();
        assertTrue(unconfigured.preHandle(optionsReq, optionsRes, new Object()));
    }

    @Test
    void excessiveRequestsFromSameIpAreRateLimitedWith429() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor(STRONG_KEY, 2);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/archive/verify/v1");
            req.setRemoteAddr("198.51.100.10");
            req.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "wrong-key");
            MockHttpServletResponse res = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(req, res, new Object()));
            assertEquals(401, res.getStatus());
        }

        // 3rd attempt from same IP is blocked with 429 even with valid key
        MockHttpServletRequest throttledReq = new MockHttpServletRequest("POST", "/api/v1/archive/verify/v1");
        throttledReq.setRemoteAddr("198.51.100.10");
        throttledReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, STRONG_KEY);
        MockHttpServletResponse throttledRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(throttledReq, throttledRes, new Object()));
        assertEquals(429, throttledRes.getStatus());
        assertEquals("60", throttledRes.getHeader("Retry-After"));
        assertTrue(throttledRes.getContentAsString().contains("urn:deprem:rate-limit-exceeded"));

        // Different IP is still allowed
        MockHttpServletRequest otherIpReq = new MockHttpServletRequest("POST", "/api/v1/archive/verify/v1");
        otherIpReq.setRemoteAddr("198.51.100.20");
        otherIpReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, STRONG_KEY);
        MockHttpServletResponse otherIpRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(otherIpReq, otherIpRes, new Object()));
    }
}
