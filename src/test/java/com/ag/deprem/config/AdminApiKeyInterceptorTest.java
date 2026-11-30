package com.ag.deprem.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiKeyInterceptorTest {

    @Test
    void blankConfiguredKeyFailsClosedWithServiceUnavailable() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor("   ");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        request.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "anything");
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
    void missingOrWrongHeaderReturnsUnauthorized() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor("super-secret-key");

        MockHttpServletRequest missingReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(missingReq, missingRes, new Object()));
        assertEquals(401, missingRes.getStatus());

        MockHttpServletRequest wrongReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        wrongReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "wrong-key");
        MockHttpServletResponse wrongRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(wrongReq, wrongRes, new Object()));
        assertEquals(401, wrongRes.getStatus());
    }

    @Test
    void matchingHeaderAllowsRequestAndOptionsBypassesAuth() throws Exception {
        AdminApiKeyInterceptor interceptor = new AdminApiKeyInterceptor("super-secret-key");

        MockHttpServletRequest validReq = new MockHttpServletRequest("POST", "/api/v1/archive/export");
        validReq.addHeader(AdminApiKeyInterceptor.ADMIN_KEY_HEADER, "  super-secret-key  ");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(validReq, validRes, new Object()));

        AdminApiKeyInterceptor unconfigured = new AdminApiKeyInterceptor("");
        MockHttpServletRequest optionsReq = new MockHttpServletRequest("OPTIONS", "/api/v1/archive/export");
        MockHttpServletResponse optionsRes = new MockHttpServletResponse();
        assertTrue(unconfigured.preHandle(optionsReq, optionsRes, new Object()));
    }
}
