package dev.bilingualsearch.ingestion;

import java.time.Instant;
import java.util.UUID;

/** A stored document as the API sees it; the text itself is not echoed back. */
record Document(UUID id, String title, String filename, DocumentStatus status, Integer chunkCount,
                String failureReason, Instant createdAt, Instant updatedAt) {
}
