package com.ag.deprem.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SourceStatusTrackerTest {

    @Test
    void initialStateIsDelayedAndErrorBeforeAnySuccess() {
        SourceStatusTracker tracker = new SourceStatusTracker();
        Instant now = Instant.parse("2026-04-12T12:00:00Z");

        assertEquals("delayed", tracker.getFreshnessStatus("AFAD", now));
        assertEquals("delayed", tracker.getFreshnessStatus("KOERI", now));

        tracker.recordFailure("KOERI", now, "Connection timeout");
        assertEquals("error", tracker.getFreshnessStatus("KOERI", now));
        assertEquals("delayed", tracker.getFreshnessStatus("AFAD", now));
    }

    @Test
    void freshnessThresholdsFollowTwentyAndSixtyMinuteBoundaries() {
        SourceStatusTracker tracker = new SourceStatusTracker();
        Instant fetchTime = Instant.parse("2026-04-12T10:00:00Z");
        tracker.recordSuccess("AFAD", fetchTime);

        assertEquals("current", tracker.getFreshnessStatus("AFAD", fetchTime));
        assertEquals("current", tracker.getFreshnessStatus("AFAD", fetchTime.plus(20, ChronoUnit.MINUTES)));
        assertEquals("delayed", tracker.getFreshnessStatus("AFAD", fetchTime.plus(21, ChronoUnit.MINUTES)));
        assertEquals("delayed", tracker.getFreshnessStatus("AFAD", fetchTime.plus(60, ChronoUnit.MINUTES)));
        assertEquals("stale", tracker.getFreshnessStatus("AFAD", fetchTime.plus(61, ChronoUnit.MINUTES)));
    }

    @Test
    void recoveryClearsErrorAndLookupIsLocaleSafe() {
        SourceStatusTracker tracker = new SourceStatusTracker();
        Instant t1 = Instant.parse("2026-04-12T10:00:00Z");
        Instant t2 = Instant.parse("2026-04-12T10:05:00Z");

        tracker.recordFailure("koeri", t1, "HTTP 503");
        assertEquals("error", tracker.getFreshnessStatus("KOERI", t1));
        assertEquals("HTTP 503", tracker.getSourceState("KOERI").getLastError());

        tracker.recordSuccess("koeri", t2);
        assertEquals("current", tracker.getFreshnessStatus("KOERI", t2.plus(5, ChronoUnit.MINUTES)));
        assertNull(tracker.getSourceState("KOERI").getLastError());
        assertEquals(t2, tracker.getLastSuccessfulFetchAt("KOERI"));
    }
}
