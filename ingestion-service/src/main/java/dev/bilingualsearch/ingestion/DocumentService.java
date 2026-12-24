package dev.bilingualsearch.ingestion;

import dev.bilingualsearch.events.DocumentUploaded;
import dev.bilingualsearch.events.Topics;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class DocumentService {

    private final DocumentRepository documents;
    private final OutboxRepository outbox;
    private final JsonMapper json;

    DocumentService(DocumentRepository documents, OutboxRepository outbox, JsonMapper json) {
        this.documents = documents;
        this.outbox = outbox;
        this.json = json;
    }

    /** Stores the document and its event in one transaction, so neither can exist without the other. */
    @Transactional
    public UUID submit(TextUpload upload) {
        UUID id = UUID.randomUUID();
        documents.insertPending(id, upload);
        var event = new DocumentUploaded(UUID.randomUUID(), id, upload.title(), upload.content(), Instant.now());
        outbox.add(Topics.DOCUMENT_UPLOADED, id.toString(), json.writeValueAsString(event));
        return id;
    }
}
