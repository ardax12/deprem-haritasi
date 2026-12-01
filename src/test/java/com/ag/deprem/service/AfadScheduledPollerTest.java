package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AfadScheduledPollerTest {

    @Mock
    private AfadApiClient apiClient;

    @Mock
    private IngestionService ingestionService;

    @Mock
    private SourceStatusTracker statusTracker;

    @Mock
    private CacheEvictionService cacheEvictionService;

    @Test
    void pollRecentEventsFetchesIngestsAndRecordsSuccess() {
        List<AfadRawEventDto> fetched = List.of(new AfadRawEventDto());
        when(apiClient.fetchEvents(any(Instant.class), any(Instant.class))).thenReturn(fetched);
        when(ingestionService.ingestAfadEvents(fetched)).thenReturn(new IngestionService.IngestionSummary());

        AfadScheduledPoller poller = new AfadScheduledPoller(apiClient, ingestionService, statusTracker, cacheEvictionService, 24);
        poller.pollRecentEvents();

        verify(statusTracker).recordAttempt(eq("AFAD"), any(Instant.class));
        verify(apiClient).fetchEvents(any(Instant.class), any(Instant.class));
        verify(ingestionService).ingestAfadEvents(fetched);
        verify(statusTracker).recordSuccess(eq("AFAD"), any(Instant.class));
        verify(cacheEvictionService).evictStatusCache();
    }

    @Test
    void pollRecentEventsRecordsFailureAndReleasesLockOnError() {
        when(apiClient.fetchEvents(any(Instant.class), any(Instant.class)))
                .thenThrow(new AfadApiClient.AfadApiException("upstream timeout"))
                .thenReturn(List.of());
        when(ingestionService.ingestAfadEvents(List.of()))
                .thenReturn(new IngestionService.IngestionSummary());

        AfadScheduledPoller poller = new AfadScheduledPoller(apiClient, ingestionService, statusTracker, cacheEvictionService, 24);
        poller.pollRecentEvents();
        poller.pollRecentEvents();

        verify(statusTracker).recordFailure(eq("AFAD"), any(Instant.class), eq("upstream timeout"));
        verify(statusTracker).recordSuccess(eq("AFAD"), any(Instant.class));
        verify(cacheEvictionService, times(2)).evictStatusCache();
    }

    @Test
    void pollRecentEventsSkipsOverlappingConcurrentExecution() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        when(apiClient.fetchEvents(any(Instant.class), any(Instant.class))).thenAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of();
        });
        when(ingestionService.ingestAfadEvents(List.of()))
                .thenReturn(new IngestionService.IngestionSummary());

        AfadScheduledPoller poller = new AfadScheduledPoller(apiClient, ingestionService, statusTracker, cacheEvictionService, 24);
        Thread first = new Thread(poller::pollRecentEvents);
        first.start();

        assertTrue(entered.await(5, TimeUnit.SECONDS));
        // Second overlapping invocation must return immediately without calling apiClient again
        poller.pollRecentEvents();

        release.countDown();
        first.join(5000);

        verify(apiClient, times(1)).fetchEvents(any(Instant.class), any(Instant.class));
    }
}
