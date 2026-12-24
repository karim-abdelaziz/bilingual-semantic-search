package dev.bilingualsearch.search;

import dev.bilingualsearch.events.DocumentUploaded;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
class IndexingService {

    private final ChunkRepository chunks;
    private final EmbeddingModel embeddingModel;
    private final TextChunker chunker;

    IndexingService(ChunkRepository chunks, EmbeddingModel embeddingModel, IndexingProperties properties) {
        this.chunks = chunks;
        this.embeddingModel = embeddingModel;
        this.chunker = new TextChunker(properties.chunkMaxChars());
    }

    /** Makes the document searchable and returns its number of chunks. Safe to call again for the same event. */
    int index(DocumentUploaded event) {
        if (event.eventId() == null || event.documentId() == null || event.title() == null || event.content() == null) {
            throw new InvalidDocumentException("The event is missing required fields");
        }
        var alreadyProcessed = chunks.processedChunkCount(event.eventId());
        if (alreadyProcessed.isPresent()) {
            return alreadyProcessed.get();
        }
        List<String> texts = chunker.chunk(event.content());
        if (texts.isEmpty()) {
            throw new InvalidDocumentException("The document has no text to index");
        }
        // Slow, so it stays outside the database transaction. The title gives short chunks some context.
        List<float[]> embeddings = embeddingModel.embedPassages(
                texts.stream().map(text -> event.title() + "\n" + text).toList());

        List<ChunkRepository.NewChunk> newChunks = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i);
            newChunks.add(new ChunkRepository.NewChunk(text, Language.detect(text),
                    TextNormalizer.normalize(event.title() + "\n" + text), embeddings.get(i)));
        }
        chunks.replaceChunks(event.eventId(), event.documentId(), event.title(), newChunks);
        return newChunks.size();
    }
}
