package com.ag.deprem.service;

import com.ag.deprem.model.dto.KoeriRawEventDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KoeriScheduledPollerTest {

    @Mock
    private KoeriApiClient apiClient;

    @Mock
    private KoeriPageParser parser;

    @Mock
    private IngestionService ingestionService;

    @Mock
    private SourceStatusTracker statusTracker;

    @Mock
    private CacheEvictionService cacheEvictionService;

    @Test
    void pollRecentEventsParsesIngestsAndRecordsSuccess() {
        KoeriRawEventDto dto = new KoeriRawEventDto();
        when(apiClient.fetchRawPage()).thenReturn("<pre>row</pre>");
        when(parser.parse("<pre>row</pre>")).thenReturn(new KoeriPageParser.ParseResult(List.of(dto), 1, 1, 0));
        when(ingestionService.ingestKoeriEvents(List.of(dto)))
                .thenReturn(new IngestionService.IngestionSummary());

        KoeriScheduledPoller poller = new KoeriScheduledPoller(apiClient, parser, ingestionService, statusTracker, cacheEvictionService);
        poller.pollRecentEvents();

        verify(ingestionService).ingestKoeriEvents(List.of(dto));
        verify(statusTracker).recordSuccess(eq("KOERI"), any(Instant.class));
        verify(cacheEvictionService).evictStatusCache();
    }

    @Test
    void pollRecentEventsRecordsFailureWhenNonEmptyPageYieldsZeroEvents() {
        when(apiClient.fetchRawPage()).thenReturn("<pre>corrupted</pre>");
        when(parser.parse("<pre>corrupted</pre>")).thenReturn(new KoeriPageParser.ParseResult(List.<KoeriRawEventDto>of(), 5, 0, 5));

        KoeriScheduledPoller poller = new KoeriScheduledPoller(apiClient, parser, ingestionService, statusTracker, cacheEvictionService);
        poller.pollRecentEvents();

        verify(ingestionService, never()).ingestKoeriEvents(any());
        verify(statusTracker).recordFailure(eq("KOERI"), any(Instant.class), contains("0 events"));
        verify(cacheEvictionService).evictStatusCache();
    }

    @Test
    void pollRecentEventsDoesNotDoubleRecordKoeriApiExceptionFailure() {
        when(apiClient.fetchRawPage()).thenThrow(new KoeriApiClient.KoeriApiException("HTTP 503"));

        KoeriScheduledPoller poller = new KoeriScheduledPoller(apiClient, parser, ingestionService, statusTracker, cacheEvictionService);
        poller.pollRecentEvents();

        verify(statusTracker, never()).recordFailure(eq("KOERI"), any(Instant.class), any());
        verify(cacheEvictionService).evictStatusCache();
    }

    @Test
    void pollRecentEventsRecordsUnexpectedParserExceptionAndSkipsConcurrentRuns() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        when(apiClient.fetchRawPage()).thenAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return "<pre>bad</pre>";
        });
        when(parser.parse("<pre>bad</pre>")).thenThrow(new RuntimeException("unexpected parser crash"));

        KoeriScheduledPoller poller = new KoeriScheduledPoller(apiClient, parser, ingestionService, statusTracker, cacheEvictionService);
        Thread first = new Thread(poller::pollRecentEvents);
        first.start();

        assertTrue(entered.await(5, TimeUnit.SECONDS));
        poller.pollRecentEvents(); // skipped while in flight

        release.countDown();
        first.join(5000);

        verify(apiClient, times(1)).fetchRawPage();
        verify(statusTracker, times(1)).recordFailure(eq("KOERI"), any(Instant.class), eq("unexpected parser crash"));
        verify(cacheEvictionService, times(1)).evictStatusCache();
    }
}
