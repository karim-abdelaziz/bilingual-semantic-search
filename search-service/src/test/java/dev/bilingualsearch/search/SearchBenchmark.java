package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;

import dev.bilingualsearch.events.DocumentUploaded;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Measures search quality and speed on XQuAD, whose paragraphs and questions exist in Arabic and in English. Uses the
 * service's own indexing and search code with the real model. The name keeps it out of {@code mvn verify}; run it with
 * {@code scripts/benchmark.sh}, which also fetches the data.
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=localhost:1", "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:1"})
@Import(SearchBenchmark.CachedModel.class)
class SearchBenchmark {

    private static final Path FOLDER = Path.of("..", "benchmark");
    private static final int DEPTH = 50;

    @TestConfiguration
    static class CachedModel {
        @Bean
        @Primary
        CachingModel cachingModel(E5OnnxEmbeddingModel model) {
            return new CachingModel(model);
        }
    }

    /** Computes every vector once, because the same texts are used in several collections, and times the queries. */
    static class CachingModel implements EmbeddingModel {

        private final EmbeddingModel model;
        final Map<String, float[]> passages = new ConcurrentHashMap<>();
        private final Map<String, float[]> queries = new ConcurrentHashMap<>();
        final Map<String, Long> queryNanos = new ConcurrentHashMap<>();

        CachingModel(EmbeddingModel model) {
            this.model = model;
        }

        @Override
        public float[] embedQuery(String query) {
            return queries.computeIfAbsent(query, q -> {
                long start = System.nanoTime();
                float[] vector = model.embedQuery(q);
                queryNanos.put(q, System.nanoTime() - start);
                return vector;
            });
        }

        @Override
        public List<float[]> embedPassages(List<String> texts) {
            List<String> missing = texts.stream().filter(text -> !passages.containsKey(text)).distinct().toList();
            List<float[]> vectors = model.embedPassages(missing);
            for (int i = 0; i < missing.size(); i++) {
                passages.put(missing.get(i), vectors.get(i));
            }
            return texts.stream().map(passages::get).toList();
        }
    }

    record Paragraph(Map<Language, String> text, List<Map<Language, String>> questions) {
    }

    @FunctionalInterface
    interface Ranking {
        List<UUID> documents(String question);
    }

    record Case(String question, UUID expected) {
    }

    /** Ranks of the expected document, 0 where it was not found. */
    static class Ranks {

        private final List<Integer> ranks = new ArrayList<>();

        static Ranks of(List<Case> cases, Ranking ranking) {
            Ranks result = new Ranks();
            result.ranks.addAll(cases.parallelStream()
                    .map(c -> ranking.documents(c.question()).indexOf(c.expected()) + 1).toList());
            return result;
        }

        void addAll(Ranks other) {
            ranks.addAll(other.ranks);
        }

        double recall(int k) {
            return ranks.stream().filter(rank -> rank > 0 && rank <= k).count() / (double) ranks.size();
        }

        double reciprocal() {
            return ranks.stream().mapToDouble(rank -> rank > 0 && rank <= 10 ? 1.0 / rank : 0).average().orElseThrow();
        }

        String row() {
            return "%.3f | %.3f | %.3f | %.3f |\n".formatted(recall(1), recall(5), recall(10), reciprocal());
        }
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres"))
            // Parallel index builds need more shared memory than Docker's 64 MB.
            .withSharedMemorySize(1L << 30);

    @Autowired SearchService search;
    @Autowired IndexingService indexing;
    @Autowired ChunkRepository chunks;
    @Autowired SearchProperties properties;
    @Autowired CachingModel model;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired JsonMapper json;

    private final StringBuilder quality = new StringBuilder();
    private final StringBuilder timing = new StringBuilder();
    private List<Paragraph> paragraphs;

    @Test
    void measure() throws Exception {
        paragraphs = load();
        String header = """
                # Benchmark results

                Written by `scripts/benchmark.sh` on %s with Java %s on %s, %d logical processors.

                """.formatted(LocalDate.now(), Runtime.version().feature(), System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors());

        // The first inferences are slower than the rest, so they are not counted.
        paragraphs.stream().limit(20).forEach(p -> model.embedQuery("Warm-up: " + p.text().get(Language.ENGLISH)));

        reset();
        for (int i = 0; i < paragraphs.size(); i++) {
            index(i, Language.ARABIC);
            index(i, Language.ENGLISH);
        }
        jdbc.sql("analyze document_chunk").update();
        // Speed first and strictly one query at a time. Quality does not depend on time, so its queries run in parallel.
        speed();
        indexComparedWithExactSearch();
        oneLanguageAtATime();
        bothLanguagesTogether();

        Files.writeString(FOLDER.resolve("results.md"), header + quality + timing);
    }

    /** Every paragraph is stored in both languages, and the language filter selects one of them. */
    private void oneLanguageAtATime() {
        quality.append("""
                ## Quality, one language at a time

                %d documents in %d chunks: %d paragraphs, each stored in both languages. The language filter restricts \
                the results to the language of the documents, so the bias correction does not apply. %d questions per row.

                | Question → documents | Ranking | Recall@1 | Recall@5 | Recall@10 | MRR@10 |
                | --- | --- | --- | --- | --- | --- |
                """.formatted(paragraphs.size() * 2, chunkCount(), paragraphs.size(), questionCount()));
        for (Language asked : Language.values()) {
            for (Language stored : Language.values()) {
                Map<String, Ranking> rankings = new LinkedHashMap<>();
                rankings.put("Cosine", q -> documents(search.semanticSearch(model.embedQuery(q), stored)));
                rankings.put("Hybrid", q -> documents(search, q, stored));
                List<Case> cases = new ArrayList<>();
                for (int i = 0; i < paragraphs.size(); i++) {
                    for (var question : paragraphs.get(i).questions()) {
                        cases.add(new Case(question.get(asked), documentId(i, stored)));
                    }
                }
                rankings.forEach((name, ranking) -> quality
                        .append("| %s → %s | %s | ".formatted(asked.code(), stored.code(), name))
                        .append(Ranks.of(cases, ranking).row()));
            }
        }
    }

    /**
     * Half of the paragraphs are stored in Arabic and the other half in English, so each question has exactly one right
     * document, among many others in both languages. A second collection swaps the languages, which lets every question
     * be asked about a document in its own language and about one in the other language.
     */
    private void bothLanguagesTogether() {
        var uncorrected = new SearchService(chunks, model, new SearchProperties(properties.candidates(),
                properties.rrfK(), properties.hnswEfSearch(), Integer.MAX_VALUE));
        Map<String, Ranking> rankings = new LinkedHashMap<>();
        rankings.put("Cosine", q -> documents(uncorrected.semanticSearch(model.embedQuery(q), null)));
        rankings.put("Cosine, bias corrected", q -> documents(search.semanticSearch(model.embedQuery(q), null)));
        rankings.put("Hybrid, bias corrected", q -> documents(search, q, null));

        Map<String, Map<String, Ranks>> byDirection = new LinkedHashMap<>();
        List<Integer> sizes = new ArrayList<>();
        for (int swap = 0; swap < 2; swap++) {
            reset();
            for (int i = 0; i < paragraphs.size(); i++) {
                index(i, languageOf(i, swap));
            }
            jdbc.sql("analyze document_chunk").update();
            sizes.add(chunkCount());
            Map<String, List<Case>> cases = new LinkedHashMap<>();
            for (Language asked : Language.values()) {
                for (int i = 0; i < paragraphs.size(); i++) {
                    Language stored = languageOf(i, swap);
                    var direction = cases.computeIfAbsent(asked.code() + " → " + stored.code(), key -> new ArrayList<>());
                    for (var question : paragraphs.get(i).questions()) {
                        direction.add(new Case(question.get(asked), documentId(i, stored)));
                    }
                }
            }
            cases.forEach((direction, questions) -> rankings.forEach((name, ranking) -> byDirection
                    .computeIfAbsent(direction, key -> new LinkedHashMap<>())
                    .computeIfAbsent(name, key -> new Ranks())
                    .addAll(Ranks.of(questions, ranking))));
        }

        quality.append("""

                ## Quality, both languages in one collection

                Two collections of %d documents (%s chunks). In each, half of the paragraphs are stored in Arabic and \
                the other half in English; the second collection swaps the halves. No language filter. %d questions per \
                row, and four times as many in the rows for all directions.

                | Question → document | Ranking | Recall@1 | Recall@5 | Recall@10 | MRR@10 |
                | --- | --- | --- | --- | --- | --- |
                """.formatted(paragraphs.size(), sizes.getFirst() + " and " + sizes.getLast(), questionCount()));
        Map<String, Ranks> all = new LinkedHashMap<>();
        byDirection.forEach((direction, byRanking) -> byRanking.forEach((name, ranks) -> {
            quality.append("| %s | %s | ".formatted(direction, name)).append(ranks.row());
            all.computeIfAbsent(name, key -> new Ranks()).addAll(ranks);
        }));
        all.forEach((name, ranks) -> quality.append("| All | %s | ".formatted(name)).append(ranks.row()));
    }

    /** One client, one query at a time, both languages searched. HTTP and token checks are not included. */
    private void speed() {
        List<Map<Language, String>> all = paragraphs.stream().flatMap(p -> p.questions().stream()).toList();
        // The first ones only warm up the code and the caches.
        all.stream().limit(200).forEach(q -> search.search(q.get(Language.ENGLISH), null, 10));
        List<String> questions = IntStream.range(200, all.size()).filter(i -> i % 4 == 0).mapToObj(all::get)
                .flatMap(q -> q.values().stream()).toList();
        List<Double> embedding = new ArrayList<>();
        List<Double> database = new ArrayList<>();
        List<Double> total = new ArrayList<>();
        for (String question : questions) {
            model.embedQuery(question);
            // The vector is cached by now, so this is the time for the database queries and the fusion.
            long start = System.nanoTime();
            search.search(question, null, 10);
            double databaseMillis = (System.nanoTime() - start) / 1e6;
            double embeddingMillis = model.queryNanos.get(question) / 1e6;
            embedding.add(embeddingMillis);
            database.add(databaseMillis);
            total.add(embeddingMillis + databaseMillis);
        }
        timing.append("""

                ## Speed of a hybrid search

                %d questions, one at a time, %d chunks, both languages searched. Without HTTP and token checks.

                | Step | p50 | p95 |
                | --- | --- | --- |
                """.formatted(questions.size(), chunkCount()));
        timing.append("| Embedding the question | ").append(percentiles(embedding));
        timing.append("| Database and fusion | ").append(percentiles(database));
        timing.append("| Total | ").append(percentiles(total));

        List<Double> roundTrip = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            long start = System.nanoTime();
            jdbc.sql("select 1").query(Integer.class).single();
            roundTrip.add((System.nanoTime() - start) / 1e6);
        }
        timing.append("""

                For comparison, `select 1` takes %s ms (p50) on the same connection, and a search needs several \
                round trips.
                """.formatted("%.1f".formatted(roundTrip.stream().sorted().toList().get(500))));
    }

    /** Compares the index of one language with a full scan, on the real vectors and on enlarged collections. */
    private void indexComparedWithExactSearch() throws SQLException, IOException {
        List<float[]> real = model.passages.entrySet().stream()
                .filter(passage -> Language.detect(passage.getKey()) == Language.ENGLISH)
                .sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
        List<String> queries = paragraphs.stream().map(p -> p.questions().getFirst())
                .flatMap(q -> q.values().stream()).map(q -> Arrays.toString(model.embedQuery(q))).toList();
        timing.append("""

                ## HNSW compared with exact search

                The %d nearest vectors for %d questions, with the service's settings (`m` and `ef_construction` at \
                their defaults, `ef_search` %d). The first row holds the real English chunks. The larger collections add \
                synthetic vectors, each a random mix of two real ones with some noise, so they show how speed grows, not \
                how good the answers are. Recall is the share of the exact results that HNSW also returns.

                | Vectors | Recall@%d | HNSW p50 | HNSW p95 | Exact p50 | Exact p95 |
                | --- | --- | --- | --- | --- | --- |
                """.formatted(DEPTH, queries.size(), properties.hnswEfSearch(), DEPTH));
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("set maintenance_work_mem = '512MB'");
            // A cached plan would survive the enable_* settings below and use the index for the exact search too.
            statement.execute("set plan_cache_mode = force_custom_plan");
            statement.execute("select set_config('hnsw.ef_search', '" + properties.hnswEfSearch() + "', false)");
            for (int size : new int[] {real.size(), 10_000, 50_000}) {
                statement.execute("drop table if exists benchmark_vector");
                statement.execute("create table benchmark_vector (id integer primary key, embedding vector(384) not null)");
                fill(connection, real, size);
                statement.execute("create index benchmark_vector_idx on benchmark_vector "
                        + "using hnsw (embedding vector_cosine_ops)");
                statement.execute("vacuum analyze benchmark_vector");

                statement.execute("set enable_seqscan = off");
                List<Double> indexMillis = new ArrayList<>();
                List<List<Integer>> approximate = nearest(connection, queries, true, indexMillis);
                statement.execute("set enable_seqscan = on");
                statement.execute("set enable_indexscan = off");
                List<Double> exactMillis = new ArrayList<>();
                List<List<Integer>> exact = nearest(connection, queries, false, exactMillis);
                statement.execute("set enable_indexscan = on");

                int shared = 0;
                for (int i = 0; i < queries.size(); i++) {
                    var both = new HashSet<>(exact.get(i));
                    both.retainAll(approximate.get(i));
                    shared += both.size();
                }
                timing.append("| %,d | %.3f | %s | %s".formatted(size, shared / (double) (queries.size() * DEPTH),
                        percentiles(indexMillis).replace(" |\n", ""), percentiles(exactMillis)));
            }
        }
    }

    private static void fill(Connection connection, List<float[]> real, int size) throws SQLException, IOException {
        var random = new Random(42);
        var copy = connection.unwrap(PGConnection.class).getCopyAPI();
        var rows = new StringBuilder();
        for (int id = 0; id < size; id++) {
            float[] vector = id < real.size() ? real.get(id) : mix(real, random);
            rows.append(id).append('\t').append(Arrays.toString(vector)).append('\n');
            if (id % 1000 == 999 || id == size - 1) {
                copy.copyIn("copy benchmark_vector from stdin", new StringReader(rows.toString()));
                rows.setLength(0);
            }
        }
    }

    /** Cosine distance ignores the length, so the result does not have to be scaled to length 1. */
    private static float[] mix(List<float[]> real, Random random) {
        float[] a = real.get(random.nextInt(real.size()));
        float[] b = real.get(random.nextInt(real.size()));
        float weight = random.nextFloat();
        float[] mixed = new float[a.length];
        for (int d = 0; d < mixed.length; d++) {
            mixed[d] = weight * a[d] + (1 - weight) * b[d] + (float) random.nextGaussian() * 0.01f;
        }
        return mixed;
    }

    private static List<List<Integer>> nearest(Connection connection, List<String> queries, boolean expectIndex,
                                               List<Double> millis) throws SQLException {
        String sql = "select id from benchmark_vector order by embedding <=> cast(? as vector) limit " + DEPTH;
        try (var plan = connection.prepareStatement("explain " + sql)) {
            plan.setString(1, queries.getFirst());
            var lines = new StringBuilder();
            for (var rs = plan.executeQuery(); rs.next();) {
                lines.append(rs.getString(1));
            }
            assertThat(lines.toString().contains("benchmark_vector_idx")).as(lines.toString()).isEqualTo(expectIndex);
        }
        List<List<Integer>> results = new ArrayList<>();
        try (var select = connection.prepareStatement(sql)) {
            // The first pass only warms the caches.
            for (int pass = 0; pass < 2; pass++) {
                results.clear();
                millis.clear();
                for (String query : queries) {
                    long start = System.nanoTime();
                    select.setString(1, query);
                    List<Integer> ids = new ArrayList<>();
                    for (var rs = select.executeQuery(); rs.next();) {
                        ids.add(rs.getInt(1));
                    }
                    millis.add((System.nanoTime() - start) / 1e6);
                    results.add(ids);
                }
            }
        }
        return results;
    }

    private static String percentiles(List<Double> millis) {
        double[] sorted = millis.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return "%.1f ms | %.1f ms |\n".formatted(sorted[sorted.length / 2], sorted[(int) (sorted.length * 0.95)]);
    }

    private void reset() {
        jdbc.sql("truncate document_chunk, processed_event").update();
        jdbc.sql("update language_embedding_total set chunk_count = 0, embedding_sum = array_fill(0::real, array[384])::vector")
                .update();
    }

    /** XQuAD's titles are English in both files, which would give the answer away, so the title stays empty. */
    private void index(int paragraph, Language language) {
        indexing.index(new DocumentUploaded(UUID.randomUUID(), documentId(paragraph, language), "",
                paragraphs.get(paragraph).text().get(language), Instant.now()));
    }

    private static Language languageOf(int paragraph, int swap) {
        return (paragraph + swap) % 2 == 0 ? Language.ARABIC : Language.ENGLISH;
    }

    private static UUID documentId(int paragraph, Language language) {
        return UUID.nameUUIDFromBytes((language.code() + paragraph).getBytes(StandardCharsets.UTF_8));
    }

    private static List<UUID> documents(List<ChunkRepository.ChunkHit> hits) {
        return hits.stream().map(ChunkRepository.ChunkHit::documentId).distinct().toList();
    }

    private static List<UUID> documents(SearchService service, String question, Language language) {
        return service.search(question, language, DEPTH).stream().map(SearchResult::documentId).toList();
    }

    private int chunkCount() {
        return jdbc.sql("select count(*) from document_chunk").query(Integer.class).single();
    }

    private int questionCount() {
        return paragraphs.stream().mapToInt(p -> p.questions().size()).sum();
    }

    private List<Paragraph> load() {
        List<JsonNode> arabic = paragraphsOf("xquad.ar.json");
        List<JsonNode> english = paragraphsOf("xquad.en.json");
        assertThat(arabic).hasSameSizeAs(english);
        List<Paragraph> result = new ArrayList<>();
        for (int i = 0; i < arabic.size(); i++) {
            JsonNode ar = arabic.get(i);
            JsonNode en = english.get(i);
            List<Map<Language, String>> questions = new ArrayList<>();
            for (int q = 0; q < ar.get("qas").size(); q++) {
                JsonNode arQuestion = ar.get("qas").get(q);
                JsonNode enQuestion = en.get("qas").get(q);
                assertThat(arQuestion.get("id")).isEqualTo(enQuestion.get("id"));
                questions.add(texts(arQuestion, enQuestion, "question"));
            }
            result.add(new Paragraph(texts(ar, en, "context"), questions));
        }
        return result;
    }

    private static Map<Language, String> texts(JsonNode arabic, JsonNode english, String field) {
        return Map.of(Language.ARABIC, arabic.get(field).asString(), Language.ENGLISH, english.get(field).asString());
    }

    private List<JsonNode> paragraphsOf(String file) {
        List<JsonNode> result = new ArrayList<>();
        json.readTree(FOLDER.resolve("data").resolve(file).toFile()).get("data")
                .forEach(article -> article.get("paragraphs").forEach(result::add));
        return result;
    }
}
