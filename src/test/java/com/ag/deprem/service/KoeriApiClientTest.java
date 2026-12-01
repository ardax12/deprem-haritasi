package com.ag.deprem.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KoeriApiClientTest {

    private static final Charset WINDOWS_1254 = Charset.forName("windows-1254");

    private HttpServer server;
    private String baseUrl;
    private SourceStatusTracker statusTracker;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        statusTracker = new SourceStatusTracker();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void fetchRawPageDecodesWindows1254TurkishCharacters() {
        String sampleHtml = "<pre>2026.10.14 13:15:30 38.4200 27.1400 7.0 -.- 3.8 -.- İZMİR-ŞİRİNYER (GÜZELBAHÇE) İlksel</pre>";
        server.createContext("/koeri", exchange -> {
            byte[] body = sampleHtml.getBytes(WINDOWS_1254);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=windows-1254");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        KoeriApiClient client = new KoeriApiClient(baseUrl + "/koeri", 2000, 2000, statusTracker, 1024 * 1024, 0L);
        String content = client.fetchRawPage();

        assertTrue(content.contains("İZMİR-ŞİRİNYER (GÜZELBAHÇE) İlksel"));
        assertNotNull(statusTracker.getSourceState("KOERI").getLastAttemptAt());
    }

    @Test
    void fetchRawPageBlocksRedirectsAndRecordsFailure() {
        AtomicInteger redirectHits = new AtomicInteger(0);
        AtomicInteger targetHits = new AtomicInteger(0);

        server.createContext("/redirect", exchange -> {
            redirectHits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", baseUrl + "/internal");
            exchange.sendResponseHeaders(301, -1);
            exchange.close();
        });
        server.createContext("/internal", exchange -> {
            targetHits.incrementAndGet();
            byte[] body = "secret".getBytes(WINDOWS_1254);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        KoeriApiClient client = new KoeriApiClient(baseUrl + "/redirect", 2000, 2000, statusTracker, 1024 * 1024, 0L);
        KoeriApiClient.KoeriApiException ex = assertThrows(KoeriApiClient.KoeriApiException.class, client::fetchRawPage);

        assertEquals(1, redirectHits.get());
        assertEquals(0, targetHits.get());
        assertTrue(ex.getMessage().contains("redirect"));
        assertNotNull(statusTracker.getSourceState("KOERI").getLastError());
    }

    @Test
    void fetchRawPageRejectsOversizedResponseBody() {
        AtomicInteger hits = new AtomicInteger(0);
        server.createContext("/oversized", exchange -> {
            hits.incrementAndGet();
            byte[] body = "A".repeat(512).getBytes(WINDOWS_1254);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        KoeriApiClient client = new KoeriApiClient(baseUrl + "/oversized", 2000, 2000, statusTracker, 128, 0L);
        assertThrows(KoeriApiClient.KoeriApiException.class, client::fetchRawPage);
        assertEquals(1, hits.get());
    }

    @Test
    void fetchRawPageRetriesTransient503AndSucceeds() {
        AtomicInteger hits = new AtomicInteger(0);
        server.createContext("/flaky", exchange -> {
            if (hits.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = "<pre>OK</pre>".getBytes(WINDOWS_1254);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        KoeriApiClient client = new KoeriApiClient(baseUrl + "/flaky", 2000, 2000, statusTracker, 1024 * 1024, 0L);
        String content = client.fetchRawPage();

        assertEquals(2, hits.get());
        assertEquals("<pre>OK</pre>", content);
    }

    @Test
    void fetchRawPageThrowsOnEmptyBody() {
        server.createContext("/empty", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });

        KoeriApiClient client = new KoeriApiClient(baseUrl + "/empty", 2000, 2000, statusTracker, 1024 * 1024, 0L);
        assertThrows(KoeriApiClient.KoeriApiException.class, client::fetchRawPage);
        assertNotNull(statusTracker.getSourceState("KOERI").getLastError());
    }
}
