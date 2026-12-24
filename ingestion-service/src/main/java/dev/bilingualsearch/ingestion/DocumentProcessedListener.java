package dev.bilingualsearch.ingestion;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.Topics;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Learns the outcome from search-service through Kafka; neither service reads the other's database. */
@Component
class DocumentProcessedListener {

    private final DocumentRepository documents;

    DocumentProcessedListener(DocumentRepository documents) {
        this.documents = documents;
    }

    @KafkaListener(topics = Topics.DOCUMENT_PROCESSED)
    void onDocumentProcessed(DocumentProcessed event) {
        switch (event.outcome()) {
            case INDEXED ->
                    documents.updateStatus(event.documentId(), DocumentStatus.INDEXED, event.chunkCount(), null);
            case FAILED ->
                    documents.updateStatus(event.documentId(), DocumentStatus.FAILED, null, event.failureReason());
        }
    }
}
