package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class E5OnnxEmbeddingModelTest {

    @Test
    void poolingIgnoresPaddingAndNormalizes() {
        float[][] tokens = {{3, 0}, {3, 8}, {100, 100}};
        assertThat(E5OnnxEmbeddingModel.meanPoolAndNormalize(tokens, new long[] {1, 1, 0})).containsExactly(0.6f, 0.8f);
    }

    /** Needs the real 490 MB model, so it only runs where EMBEDDING_MODEL_DIR points at one. */
    @Test
    @EnabledIfEnvironmentVariable(named = "EMBEDDING_MODEL_DIR", matches = ".+")
    void realModelPlacesTranslationsCloserThanOtherTopics() throws Exception {
        var model = new E5OnnxEmbeddingModel(Path.of(System.getenv("EMBEDDING_MODEL_DIR")), 16);
        try {
            float[] query = model.embedQuery("كيف يصنع النحل العسل؟");
            var passages = model.embedPassages(List.of(
                    "Honey bees turn nectar into honey inside the hive.",
                    "Lighthouses warned ships about dangerous rocks."));

            assertThat(query).hasSize(EmbeddingModel.DIMENSIONS);
            assertThat(dot(query, passages.get(0))).isGreaterThan(dot(query, passages.get(1)) + 0.03);
        } finally {
            model.close();
        }
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }
}
