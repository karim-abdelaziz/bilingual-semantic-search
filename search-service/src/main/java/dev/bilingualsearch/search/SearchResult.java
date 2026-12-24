package dev.bilingualsearch.search;

import java.util.List;
import java.util.UUID;

/**
 * The best matching chunk of one document.
 *
 * @param score      fused rank score; only meaningful for ordering results of the same query
 * @param similarity cosine similarity between the query and the snippet
 * @param matchedBy  which of the two searches found the snippet
 */
record SearchResult(UUID documentId, String title, String snippet, Language language, double score, double similarity,
                    List<MatchType> matchedBy) {

    enum MatchType { SEMANTIC, KEYWORD }
}
