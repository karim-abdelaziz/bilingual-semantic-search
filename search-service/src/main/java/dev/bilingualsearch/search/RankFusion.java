package dev.bilingualsearch.search;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reciprocal rank fusion: every list adds 1 / (k + rank) to each item it contains. It uses ranks only, which avoids
 * comparing cosine similarity with a text rank that has a completely different scale.
 */
final class RankFusion {

    private RankFusion() {
    }

    /** Returns the items by descending score; ties keep the order in which the items were first seen. */
    static <T> Map<T, Double> fuse(int k, List<List<T>> rankings) {
        Map<T, Double> scores = new LinkedHashMap<>();
        for (List<T> ranking : rankings) {
            for (int i = 0; i < ranking.size(); i++) {
                scores.merge(ranking.get(i), 1.0 / (k + i + 1), Double::sum);
            }
        }
        return scores.entrySet().stream()
                .sorted(Map.Entry.<T, Double>comparingByValue().reversed())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }
}
