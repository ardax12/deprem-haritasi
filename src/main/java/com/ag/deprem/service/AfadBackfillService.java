package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.BackfillResultDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class AfadBackfillService {

    private static final Logger log = LoggerFactory.getLogger(AfadBackfillService.class);
    static final Duration MAX_BACKFILL_SPAN = Duration.ofDays(31);

    private final AfadApiClient apiClient;
    private final IngestionService ingestionService;
    private final int chunkHours;
    private final long delayMs;
    private final boolean backfillEnabled;
    private final boolean retentionEnabled;
    private final int retentionDays;
    private final AtomicBoolean isBackfilling = new AtomicBoolean(false);

    public AfadBackfillService(AfadApiClient apiClient,
                               IngestionService ingestionService,
                               int chunkHours,
                               long delayMs,
                               boolean backfillEnabled) {
        this(apiClient, ingestionService, chunkHours, delayMs, backfillEnabled, false, 30);
    }

    @Autowired
    public AfadBackfillService(AfadApiClient apiClient,
                               IngestionService ingestionService,
                               @Value("${afad.backfill.chunk-hours:24}") int chunkHours,
                               @Value("${afad.backfill.delay-ms:500}") long delayMs,
                               @Value("${afad.backfill.enabled:false}") boolean backfillEnabled,
                               @Value("${app.retention.enabled:true}") boolean retentionEnabled,
                               @Value("${app.retention.days:30}") int retentionDays) {
        this.apiClient = apiClient;
        this.ingestionService = ingestionService;
        this.chunkHours = Math.max(1, chunkHours);
        this.delayMs = Math.max(0, delayMs);
        this.backfillEnabled = backfillEnabled;
        this.retentionEnabled = retentionEnabled;
        this.retentionDays = Math.max(1, retentionDays);
    }

    /**
     * Executes backfill for a given date range, breaking it down into rate-limited polite chunks.
     */
    public BackfillResultDto runBackfill(Instant start, Instant end) {
        if (start == null || end == null || !start.isBefore(end)) {
            throw new IllegalArgumentException("Parameter 'start' must be strictly before 'end'");
        }
        if (Duration.between(start, end).compareTo(MAX_BACKFILL_SPAN) > 0) {
            throw new IllegalArgumentException("Backfill time window cannot exceed 31 days");
        }

        if (!isBackfilling.compareAndSet(false, true)) {
            throw new IllegalStateException("AFAD backfill operation is already in progress");
        }

        try {
            log.info("Starting AFAD historical backfill from {} to {} in {}-hour chunks", start, end, chunkHours);

            int totalFetched = 0;
            int inserted = 0;
            int updated = 0;
            int unchanged = 0;
            int rejected = 0;
            int chunksProcessed = 0;
            int failedChunks = 0;

            Instant currentChunkStart = start;
            Duration chunkDuration = Duration.ofHours(chunkHours);

            while (currentChunkStart.isBefore(end)) {
                Instant currentChunkEnd = currentChunkStart.plus(chunkDuration);
                if (currentChunkEnd.isAfter(end)) {
                    currentChunkEnd = end;
                }

                try {
                    log.info("Backfilling chunk #{}: [{} to {}]", chunksProcessed + 1, currentChunkStart, currentChunkEnd);
                    List<AfadRawEventDto> rawEvents = apiClient.fetchEvents(currentChunkStart, currentChunkEnd);
                    totalFetched += rawEvents.size();

                    IngestionService.IngestionSummary summary = ingestionService.ingestAfadEvents(rawEvents);
                    inserted += summary.getInserted();
                    updated += summary.getUpdated();
                    unchanged += summary.getUnchanged();
                    rejected += summary.getRejected();
                    chunksProcessed++;

                    // Polite delay between requests to prevent overloading AFAD API
                    if (currentChunkEnd.isBefore(end) && delayMs > 0) {
                        try {
                            Thread.sleep(delayMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            log.warn("Backfill interrupted during delay sleep");
                            break;
                        }
                    }
                } catch (Exception e) {
                    failedChunks++;
                    log.error("Error backfilling chunk [{} to {}]: {}", currentChunkStart, currentChunkEnd, e.getMessage(), e);
                }

                currentChunkStart = currentChunkEnd;
            }

            boolean success = failedChunks == 0;
            String message = success
                    ? "Tarihsel katalog taraması başarıyla tamamlandı."
                    : String.format("Katalog taraması sırasında %d parça başarısız oldu.", failedChunks);

            log.info("AFAD backfill finished: processed {} chunks (failed: {}), {} events fetched (inserted: {}, updated: {}, unchanged: {}, rejected: {})",
                    chunksProcessed, failedChunks, totalFetched, inserted, updated, unchanged, rejected);

            return new BackfillResultDto(
                    start,
                    end,
                    totalFetched,
                    inserted,
                    updated,
                    unchanged,
                    rejected,
                    chunksProcessed,
                    success,
                    message
            );
        } finally {
            isBackfilling.set(false);
        }
    }

    /**
     * Hourly or daily scheduled background backfill (when enabled by configuration).
     */
    @Scheduled(cron = "${afad.backfill.cron:0 0 4 * * *}", zone = "UTC")
    public void scheduledDailyBackfill() {
        if (!backfillEnabled) {
            return;
        }
        if (isBackfilling.get()) {
            log.warn("Backfill is already running, skipping scheduled daily backfill.");
            return;
        }
        Instant now = Instant.now();
        Instant end;
        Instant start;
        if (retentionEnabled) {
            // Stay strictly inside the retention horizon so backfill never re-imports purged records.
            Instant retentionCutoff = now.minus(retentionDays, ChronoUnit.DAYS);
            long lookbackDays = Math.max(1, retentionDays - 1L);
            end = now.minus(lookbackDays, ChronoUnit.DAYS);
            start = end.minus(chunkHours, ChronoUnit.HOURS);
            if (start.isBefore(retentionCutoff)) {
                start = retentionCutoff;
            }
            if (!start.isBefore(end)) {
                log.info("Skipping scheduled backfill: retention window ({}d) leaves no safe backfill span", retentionDays);
                return;
            }
        } else {
            end = now.minus(30, ChronoUnit.DAYS);
            start = end.minus(chunkHours, ChronoUnit.HOURS);
        }
        log.info("Executing scheduled backfill task for [{} to {}]", start, end);
        runBackfill(start, end);
    }
}
