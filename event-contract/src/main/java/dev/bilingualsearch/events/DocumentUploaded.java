package dev.bilingualsearch.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by ingestion-service. Carries the full text, so the consumer never has to call back or read the
 * producer's database.
 *
 * @param eventId unique per event and stable across redeliveries; the consumer's idempotency key
 */
public record DocumentUploaded(UUID eventId, UUID documentId, String title, String content, Instant occurredAt) {
}
