package dev.bilingualsearch.ingestion;

import dev.bilingualsearch.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.converter.StringJacksonJsonMessageConverter;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class KafkaConfig {

    @Bean
    NewTopic documentUploadedTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_UPLOADED).partitions(Topics.PARTITIONS).build();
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
     * Status updates only fail on infrastructure problems, so they are retried until they succeed instead of being
     * dropped. Unreadable messages are not retried by Spring Kafka; they are logged and skipped.
     */
    @Bean
    DefaultErrorHandler statusErrorHandler() {
        var backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(30_000);
        return new DefaultErrorHandler(backOff);
    }
}
