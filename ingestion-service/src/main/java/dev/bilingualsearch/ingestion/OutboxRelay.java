package dev.bilingualsearch.ingestion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves events from the outbox table to Kafka. A crash between the broker's acknowledgement and the delete sends the
 * event again, so delivery is at least once and consumers must be idempotent.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final int batchSize;

    OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka,
                @Value("${outbox.batch-size}") int batchSize) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval}")
    @Transactional
    public void relay() {
        Map<Long, CompletableFuture<?>> sends = new LinkedHashMap<>();
        for (var event : outbox.lockNextBatch(batchSize)) {
            sends.put(event.id(), send(event));
        }
        List<Long> delivered = new ArrayList<>();
        sends.forEach((id, send) -> {
            try {
                send.join();
                delivered.add(id);
            } catch (RuntimeException e) {
                log.warn("Outbox event {} was not published and will be retried: {}", id, e.getMessage());
            }
        });
        if (!delivered.isEmpty()) {
            outbox.delete(delivered);
        }
    }

    private CompletableFuture<?> send(OutboxRepository.OutboxEvent event) {
        try {
            return kafka.send(event.topic(), event.recordKey(), event.payload());
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
