package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AfadApiClientTest {

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void fetchEventsParsesValidJsonPayload() {
        String json = """
                [
                  {
                    "eventID": "731199",
                    "location": "Marmara Denizi",
                    "latitude": 40.82,
                    "longitude": 28.15,
                    "depth": 7.5,
                    "type": "ML",
                    "magnitude": 4.2,
                    "date": "2026-10-14T10:00:00"
                  }
                ]
                """;
        server.createContext("/afad", exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        AfadApiClient client = new AfadApiClient(baseUrl + "/afad", objectMapper, 2000, 2000, 1024 * 1024, 0L);
        List<AfadRawEventDto> events = client.fetchEvents(
                Instant.parse("2026-10-14T00:00:00Z"),
                Instant.parse("2026-10-14T12:00:00Z")
        );

        assertEquals(1, events.size());
        assertEquals("731199", events.get(0).getEventId());
        assertEquals("4.2", events.get(0).getMagnitude());
    }

    @Test
    void fetchEventsDoesNotFollowHttpRedirectsAndFailsFast() {
        AtomicInteger redirectHits = new AtomicInteger(0);
        AtomicInteger targetHits = new AtomicInteger(0);

        server.createContext("/redirect", exchange -> {
            redirectHits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", baseUrl + "/secret");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/secret", exchange -> {
            targetHits.incrementAndGet();
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        AfadApiClient client = new AfadApiClient(baseUrl + "/redirect", objectMapper, 2000, 2000, 1024 * 1024, 0L);
        AfadApiClient.AfadApiException ex = assertThrows(AfadApiClient.AfadApiException.class, () ->
                client.fetchEvents(Instant.parse("2026-10-14T00:00:00Z"), Instant.parse("2026-10-14T12:00:00Z"))
        );

        assertEquals(1, redirectHits.get());
        assertEquals(0, targetHits.get());
        assertTrue(ex.getMessage().contains("redirect"));
    }

    @Test
    void fetchEventsRejectsOversizedChunkedPayloadWithoutRetrying() {
        AtomicInteger hits = new AtomicInteger(0);
        server.createContext("/huge", exchange -> {
            hits.incrementAndGet();
            // Chunked transfer (length 0) exceeding 128-byte cap
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("[" .getBytes(StandardCharsets.UTF_8));
                os.write(" ".repeat(512).getBytes(StandardCharsets.UTF_8));
                os.write("]".getBytes(StandardCharsets.UTF_8));
            }
        });

        AfadApiClient client = new AfadApiClient(baseUrl + "/huge", objectMapper, 2000, 2000, 128, 0L);
        assertThrows(AfadApiClient.AfadApiException.class, () ->
                client.fetchEvents(Instant.parse("2026-10-14T00:00:00Z"), Instant.parse("2026-10-14T12:00:00Z"))
        );
        assertEquals(1, hits.get());
    }

    @Test
    void fetchEventsRetriesTransient5xxAndSucceeds() {
        AtomicInteger hits = new AtomicInteger(0);
        server.createContext("/flaky", exchange -> {
            int attempt = hits.incrementAndGet();
            if (attempt < 2) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        AfadApiClient client = new AfadApiClient(baseUrl + "/flaky", objectMapper, 2000, 2000, 1024 * 1024, 0L);
        List<AfadRawEventDto> events = client.fetchEvents(
                Instant.parse("2026-10-14T00:00:00Z"),
                Instant.parse("2026-10-14T12:00:00Z")
        );

        assertEquals(2, hits.get());
        assertTrue(events.isEmpty());
    }

    @Test
    void fetchEventsFailsFastOn400ClientErrorWithoutRetrying() {
        AtomicInteger hits = new AtomicInteger(0);
        server.createContext("/bad", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
        });

        AfadApiClient client = new AfadApiClient(baseUrl + "/bad", objectMapper, 2000, 2000, 1024 * 1024, 0L);
        assertThrows(AfadApiClient.AfadApiException.class, () ->
                client.fetchEvents(Instant.parse("2026-10-14T00:00:00Z"), Instant.parse("2026-10-14T12:00:00Z"))
        );
        assertEquals(1, hits.get());
    }
}
