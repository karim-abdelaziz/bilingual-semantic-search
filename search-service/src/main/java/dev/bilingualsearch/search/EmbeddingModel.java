package dev.bilingualsearch.search;

import java.util.List;

/**
 * Turns text into vectors. Queries and passages are separate because many retrieval models encode them differently.
 * To add a model, implement this interface, activate it with a new {@code embedding.provider} value and, if the number
 * of dimensions differs, migrate the vector column and re-index.
 */
interface EmbeddingModel {

    /** Must match the vector column in document_chunk. */
    int DIMENSIONS = 384;

    float[] embedQuery(String query);

    /** Returns one vector per passage, in the same order. */
    List<float[]> embedPassages(List<String> passages);
}
