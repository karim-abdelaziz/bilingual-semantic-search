package dev.bilingualsearch.search;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.Topics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class StatusPublisher {

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    StatusPublisher(KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    /** Waits for the broker, so that a failed send fails the record being handled and it is delivered again. */
    void publish(DocumentProcessed event) {
        kafka.send(Topics.DOCUMENT_PROCESSED, event.documentId().toString(), json.writeValueAsString(event)).join();
    }
}
