package dev.bilingualsearch.events;

import java.time.Instant;
import java.util.UUID;

/** Published by search-service once a document is searchable, or once it has been given up on. */
public record DocumentProcessed(UUID documentId, Outcome outcome, int chunkCount, String failureReason,
                                Instant occurredAt) {

    public enum Outcome { INDEXED, FAILED }

    public static DocumentProcessed indexed(UUID documentId, int chunkCount) {
        return new DocumentProcessed(documentId, Outcome.INDEXED, chunkCount, null, Instant.now());
    }

    public static DocumentProcessed failed(UUID documentId, String reason) {
        return new DocumentProcessed(documentId, Outcome.FAILED, 0, reason, Instant.now());
    }
}
