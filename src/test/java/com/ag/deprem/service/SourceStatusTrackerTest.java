package com.ag.deprem.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class SourceStatusTrackerTest {

    @Test
    void readMethodsDoNotAllocateEntriesForUnknownSources() {
        SourceStatusTracker tracker = new SourceStatusTracker();
        assertEquals(2, tracker.getTrackedSourceCount());

        Instant now = Instant.now();
        for (int i = 0; i < 100; i++) {
            String unknown = "ARBITRARY_SOURCE_" + i;
            assertEquals("delayed", tracker.getFreshnessStatus(unknown, now));
            assertNull(tracker.getLastSuccessfulFetchAt(unknown));
        }

        assertEquals(2, tracker.getTrackedSourceCount(),
                "Read-only status queries must never grow SourceStatusTracker map");
    }
}
