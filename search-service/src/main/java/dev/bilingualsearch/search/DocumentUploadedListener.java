package dev.bilingualsearch.search;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.DocumentUploaded;
import dev.bilingualsearch.events.Topics;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class DocumentUploadedListener {

    private final IndexingService indexing;
    private final StatusPublisher status;

    DocumentUploadedListener(IndexingService indexing, StatusPublisher status) {
        this.indexing = indexing;
        this.status = status;
    }

    /**
     * The chunks are committed first, then the status is published, then the offset is committed. A crash at any point
     * redelivers the event: indexing is skipped if it was done, and the status is published again.
     */
    @KafkaListener(topics = Topics.DOCUMENT_UPLOADED)
    void onDocumentUploaded(DocumentUploaded event) {
        int chunkCount = indexing.index(event);
        status.publish(DocumentProcessed.indexed(event.documentId(), chunkCount));
    }
}
