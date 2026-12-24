package dev.bilingualsearch.search;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs intfloat/multilingual-e5-small on the CPU inside this JVM. */
@Component
@ConditionalOnProperty(name = "embedding.provider", havingValue = "onnx-e5")
class E5OnnxEmbeddingModel implements EmbeddingModel {

    private static final int MAX_TOKENS = 512;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;
    private final int batchSize;

    E5OnnxEmbeddingModel(@Value("${embedding.model-dir}") Path modelDir,
                         @Value("${embedding.batch-size}") int batchSize) throws OrtException, IOException {
        this.session = environment.createSession(modelDir.resolve("model.onnx").toString());
        this.tokenizer = HuggingFaceTokenizer.builder()
                .optTokenizerPath(modelDir.resolve("tokenizer.json"))
                .optMaxLength(MAX_TOKENS)
                .optTruncation(true)
                .optPadding(true)
                .build();
        this.batchSize = batchSize;
    }

    // E5 was trained with these two prefixes; leaving them out noticeably lowers retrieval quality.

    @Override
    public float[] embedQuery(String query) {
        return embed(List.of("query: " + query)).getFirst();
    }

    @Override
    public List<float[]> embedPassages(List<String> passages) {
        List<float[]> vectors = new ArrayList<>(passages.size());
        for (int from = 0; from < passages.size(); from += batchSize) {
            var batch = passages.subList(from, Math.min(from + batchSize, passages.size()));
            vectors.addAll(embed(batch.stream().map(p -> "passage: " + p).toList()));
        }
        return vectors;
    }

    private List<float[]> embed(List<String> texts) {
        Encoding[] encodings = tokenizer.batchEncode(texts);
        Map<String, OnnxTensor> inputs = new HashMap<>();
        try {
            inputs.put("input_ids", tensor(encodings, Encoding::getIds));
            inputs.put("attention_mask", tensor(encodings, Encoding::getAttentionMask));
            if (session.getInputNames().contains("token_type_ids")) {
                inputs.put("token_type_ids", tensor(encodings, Encoding::getTypeIds));
            }
            try (OrtSession.Result result = session.run(inputs)) {
                float[][][] tokenVectors = (float[][][]) result.get(0).getValue();
                List<float[]> pooled = new ArrayList<>(encodings.length);
                for (int i = 0; i < encodings.length; i++) {
                    pooled.add(meanPoolAndNormalize(tokenVectors[i], encodings[i].getAttentionMask()));
                }
                return pooled;
            }
        } catch (OrtException e) {
            throw new IllegalStateException("The embedding model failed", e);
        } finally {
            inputs.values().forEach(OnnxTensor::close);
        }
    }

    private OnnxTensor tensor(Encoding[] encodings, Function<Encoding, long[]> field) throws OrtException {
        return OnnxTensor.createTensor(environment, Arrays.stream(encodings).map(field).toArray(long[][]::new));
    }

    /** Averages the token vectors, ignoring padding, and scales the result to length 1. */
    static float[] meanPoolAndNormalize(float[][] tokenVectors, long[] attentionMask) {
        float[] vector = new float[tokenVectors[0].length];
        for (int token = 0; token < tokenVectors.length; token++) {
            if (attentionMask[token] == 1) {
                for (int d = 0; d < vector.length; d++) {
                    vector[d] += tokenVectors[token][d];
                }
            }
        }
        double squares = 0;
        for (float v : vector) {
            squares += v * v;
        }
        // Dividing by the length makes a separate division by the token count unnecessary.
        float length = (float) Math.sqrt(squares);
        for (int d = 0; d < vector.length; d++) {
            vector[d] /= length;
        }
        return vector;
    }

    @PreDestroy
    void close() throws OrtException {
        session.close();
        tokenizer.close();
    }
}
