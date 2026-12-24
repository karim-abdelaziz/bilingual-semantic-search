package dev.bilingualsearch.search;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Stand-in for the real model: a word and its translation share a dimension, so cross-language search can be tested
 * quickly and predictably. Like real multilingual models it also has a strong language component, so an unrelated text
 * in the query's language is closer than a translation. It says nothing about the quality of the real model.
 */
class ConceptEmbeddingModel implements EmbeddingModel {

    static final String FAILURE_MARKER = "embedding-must-fail";

    private static final Map<String, Integer> CONCEPTS = Map.of(
            "bees", 0, "النحل", 0, "honey", 1, "العسل", 1, "palm", 2, "النخيل", 2, "dates", 3, "التمر", 3);

    final AtomicInteger failures = new AtomicInteger();
    final AtomicInteger passageCalls = new AtomicInteger();

    @Override
    public float[] embedQuery(String query) {
        return embed(query);
    }

    @Override
    public List<float[]> embedPassages(List<String> passages) {
        passageCalls.incrementAndGet();
        if (passages.stream().anyMatch(p -> p.contains(FAILURE_MARKER))) {
            failures.incrementAndGet();
            throw new IllegalStateException("Simulated model failure");
        }
        return passages.stream().map(ConceptEmbeddingModel::embed).toList();
    }

    private static float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        vector[Language.detect(text) == Language.ARABIC ? 10 : 11] = 2;
        for (String word : text.toLowerCase().split("[^\\p{L}]+")) {
            Integer concept = CONCEPTS.get(word);
            if (concept != null) {
                vector[concept] = 1;
            }
        }
        double length = Math.sqrt(IntStream.range(0, DIMENSIONS).mapToDouble(i -> vector[i] * vector[i]).sum());
        for (int i = 0; i < DIMENSIONS; i++) {
            vector[i] /= (float) length;
        }
        return vector;
    }
}
