package dev.bilingualsearch.search;

import dev.bilingualsearch.search.ChunkRepository.ChunkHit;
import dev.bilingualsearch.search.SearchResult.MatchType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class SearchService {

    private final ChunkRepository chunks;
    private final EmbeddingModel embeddingModel;
    private final SearchProperties properties;

    SearchService(ChunkRepository chunks, EmbeddingModel embeddingModel, SearchProperties properties) {
        this.chunks = chunks;
        this.embeddingModel = embeddingModel;
        this.properties = properties;
    }

    /** @param language restricts the results to documents in this language; null searches both */
    List<SearchResult> search(String query, Language language, int limit) {
        float[] embedding = embeddingModel.embedQuery(query);
        List<ChunkHit> semantic = semanticSearch(embedding, language);
        String keywords = TextNormalizer.keywordQuery(query);
        List<ChunkHit> keyword = keywords.isBlank() ? List.of() : chunks.keywordSearch(keywords, embedding, language);

        Map<Long, ChunkHit> hits = new HashMap<>();
        semantic.forEach(hit -> hits.put(hit.id(), hit));
        keyword.forEach(hit -> hits.put(hit.id(), hit));
        List<Long> semanticIds = semantic.stream().map(ChunkHit::id).toList();
        List<Long> keywordIds = keyword.stream().map(ChunkHit::id).toList();

        List<SearchResult> results = new ArrayList<>();
        Set<UUID> seenDocuments = new HashSet<>();
        for (var entry : RankFusion.fuse(properties.rrfK(), List.of(semanticIds, keywordIds)).entrySet()) {
            ChunkHit hit = hits.get(entry.getKey());
            // Chunks arrive best first, so the first one of a document represents it.
            if (results.size() < limit && seenDocuments.add(hit.documentId())) {
                List<MatchType> matchedBy = new ArrayList<>();
                if (semanticIds.contains(hit.id())) {
                    matchedBy.add(MatchType.SEMANTIC);
                }
                if (keywordIds.contains(hit.id())) {
                    matchedBy.add(MatchType.KEYWORD);
                }
                results.add(new SearchResult(hit.documentId(), hit.title(), hit.content(), hit.language(),
                        entry.getValue(), hit.similarity(), matchedBy));
            }
        }
        return results;
    }

    /**
     * Multilingual models place texts of the same language closer together, whatever they are about. Ranked by plain
     * cosine similarity, an unrelated document in the query's language often beats the right one in the other language.
     * So each hit is judged by how far it stands out from the query's average similarity to its own language. With very
     * few chunks that average says little, and plain similarity is used.
     */
    List<ChunkHit> semanticSearch(float[] embedding, Language language) {
        if (language != null) {
            return chunks.semanticSearch(embedding, language);
        }
        Map<Language, Double> averages = chunks.averageSimilarity(embedding, properties.biasCorrectionMinChunks());
        boolean correctBias = averages.size() == Language.values().length;
        Comparator<ChunkHit> byRelevance = Comparator.comparingDouble(
                hit -> hit.similarity() - (correctBias ? averages.get(hit.language()) : 0));
        return Arrays.stream(Language.values())
                .flatMap(each -> chunks.semanticSearch(embedding, each).stream())
                .sorted(byRelevance.reversed())
                .limit(properties.candidates())
                .toList();
    }
}
