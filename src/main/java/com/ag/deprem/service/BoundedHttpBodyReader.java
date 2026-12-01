package com.ag.deprem.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Bounded stream reader protecting upstream HTTP fetchers from unbounded payloads and OOM.
 */
final class BoundedHttpBodyReader {

    static final class ResponseTooLargeException extends RuntimeException {
        ResponseTooLargeException(String message) {
            super(message);
        }
    }

    private static final int BUFFER_SIZE = 8192;

    private BoundedHttpBodyReader() {
    }

    static byte[] readBounded(InputStream inputStream, long declaredContentLength, int maxBytes, String sourceName)
            throws IOException {
        if (declaredContentLength > maxBytes) {
            throw new ResponseTooLargeException(
                    sourceName + " response Content-Length (" + declaredContentLength
                            + " bytes) exceeds maximum allowed limit (" + maxBytes + " bytes)"
            );
        }

        if (inputStream == null) {
            return new byte[0];
        }

        int initialCapacity = (declaredContentLength > 0 && declaredContentLength <= maxBytes)
                ? (int) Math.min(declaredContentLength, 65_536L)
                : 8192;
        ByteArrayOutputStream out = new ByteArrayOutputStream(initialCapacity);
        byte[] buffer = new byte[BUFFER_SIZE];
        long totalRead = 0L;
        int bytesRead;

        while ((bytesRead = inputStream.read(buffer)) != -1) {
            totalRead += bytesRead;
            if (totalRead > maxBytes) {
                throw new ResponseTooLargeException(
                        sourceName + " response body exceeded maximum allowed limit (" + maxBytes + " bytes)"
                );
            }
            out.write(buffer, 0, bytesRead);
        }

        return out.toByteArray();
    }
}
