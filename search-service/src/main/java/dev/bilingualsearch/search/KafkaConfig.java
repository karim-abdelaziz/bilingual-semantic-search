package dev.bilingualsearch.search;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.Topics;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.converter.StringJacksonJsonMessageConverter;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    @Bean
    NewTopic documentUploadedTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_UPLOADED).partitions(Topics.PARTITIONS).build();
    }

    /** Needs at least as many partitions as the source topic: a dead letter keeps its partition number. */
    @Bean
    NewTopic documentUploadedDeadLetterTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_UPLOADED_DLT).partitions(Topics.PARTITIONS).build();
    }

    @Bean
    NewTopic documentProcessedTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_PROCESSED).partitions(Topics.PARTITIONS).build();
    }

    @Bean
    StringJacksonJsonMessageConverter messageConverter(JsonMapper jsonMapper) {
        return new StringJacksonJsonMessageConverter(jsonMapper);
    }

    /**
     * Retries with exponential backoff, then moves the event to the dead-letter topic and reports the document as
     * failed. Unreadable JSON and invalid documents skip the retries. If the recovery itself fails, the event is
     * delivered again.
     */
    @Bean
    DefaultErrorHandler indexingErrorHandler(KafkaTemplate<String, String> kafka, StatusPublisher status,
                                             IndexingProperties properties) {
        var backOff = new ExponentialBackOffWithMaxRetries(properties.maxRetries());
        backOff.setInitialInterval(properties.retryInitialInterval().toMillis());
        backOff.setMultiplier(properties.retryMultiplier());

        var deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (failed, e) -> new TopicPartition(Topics.DOCUMENT_UPLOADED_DLT, failed.partition()));

        var handler = new DefaultErrorHandler((failed, e) -> {
            log.error("Giving up on event for document {}", failed.key(), e);
            deadLetters.accept(failed, e);
            reportFailure(status, failed.key(), e);
        }, backOff);
        handler.addNotRetryableExceptions(InvalidDocumentException.class);
        return handler;
    }

    /** Uses the record key because the payload may be the very thing that could not be read. */
    private static void reportFailure(StatusPublisher status, Object key, Exception e) {
        UUID documentId;
        try {
            documentId = UUID.fromString(String.valueOf(key));
        } catch (IllegalArgumentException notAnId) {
            log.warn("The failed event has no document id as its key, so no status was published");
            return;
        }
        String reason = NestedExceptionUtils.getMostSpecificCause(e) instanceof InvalidDocumentException invalid
                ? invalid.getMessage()
                : "Indexing failed; the event was moved to the dead-letter topic";
        status.publish(DocumentProcessed.failed(documentId, reason));
    }
}
