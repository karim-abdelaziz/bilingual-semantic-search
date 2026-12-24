package dev.bilingualsearch.search;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("indexing")
record IndexingProperties(int chunkMaxChars, int maxRetries, Duration retryInitialInterval, double retryMultiplier) {
}
