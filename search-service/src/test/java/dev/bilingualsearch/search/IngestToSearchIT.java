package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.DocumentUploaded;
import dev.bilingualsearch.events.Topics;
import dev.bilingualsearch.security.TestIdentityProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the service against real Kafka and PostgreSQL, from the uploaded event to the search API. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "embedding.provider=test", "indexing.retry-initial-interval=50ms"})
@AutoConfigureRestTestClient
@Import(IngestToSearchIT.TestModel.class)
class IngestToSearchIT {

    @TestConfiguration
    static class TestModel {
        @Bean
        ConceptEmbeddingModel embeddingModel() {
            return new ConceptEmbeddingModel();
        }
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres"));

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    private static final TestIdentityProvider IDENTITY = new TestIdentityProvider();

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) {
        IDENTITY.register(registry);
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired ConceptEmbeddingModel model;
    @Autowired RestTestClient http;

    private KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> received = new ArrayList<>();

    @BeforeEach
    void listen() {
        http = http.mutate().defaultHeader(HttpHeaders.AUTHORIZATION, IDENTITY.bearer("reader")).build();
        consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "group.id", UUID.randomUUID().toString(), "auto.offset.reset", "earliest"),
                new StringDeserializer(), new StringDeserializer());
        consumer.subscribe(List.of(Topics.DOCUMENT_PROCESSED, Topics.DOCUMENT_UPLOADED_DLT));
    }

    @AfterEach
    void stopListening() {
        consumer.close();
    }

    @Test
    void findsDocumentsAcrossLanguagesInBothDirections() {
        UUID english = upload("Beekeeping", "Bees collect nectar and store honey in the hive.").documentId();
        UUID arabic = upload("زراعة النخيل", "يزرع المزارعون النخيل لإنتاج التمر.").documentId();
        // Unrelated documents that the language bias would put first if it were not corrected.
        List<UUID> all = List.of(english, arabic,
                upload("Tea", "Tea is served hot.").documentId(), upload("Rain", "Rain fell all day.").documentId(),
                upload("الشاي", "يقدم الشاي ساخنا.").documentId(), upload("المطر", "هطل المطر طوال اليوم.").documentId());
        all.forEach(id -> awaitStatuses(id, 1));

        JsonNode arabicQuery = search("كيف يصنع النحل العسل؟", "").get(0);
        assertThat(arabicQuery.get("documentId").asString()).isEqualTo(english.toString());
        assertThat(arabicQuery.get("language").asString()).isEqualTo("en");
        assertThat(arabicQuery.get("snippet").asString()).contains("nectar");
        assertThat(arabicQuery.get("matchedBy").toString()).isEqualTo("[\"SEMANTIC\"]");

        JsonNode englishQuery = search("palm dates", "").get(0);
        assertThat(englishQuery.get("documentId").asString()).isEqualTo(arabic.toString());
        assertThat(englishQuery.get("language").asString()).isEqualTo("ar");

        // Different spelling (no hamza, haa instead of taa marbuta) still matches by keyword.
        assertThat(search("زراعه النخيل", "").get(0).get("matchedBy").toString()).contains("KEYWORD");
        assertThat(search("bees", "&language=ar")).allSatisfy(
                hit -> assertThat(hit.get("language").asString()).isEqualTo("ar"));
    }

    @Test
    void redeliveredEventDoesNotDuplicateChunksButReportsStatusAgain() {
        DocumentUploaded event = upload("Tides", "The moon pulls the sea. Tides follow twice a day.");
        awaitStatuses(event.documentId(), 1);
        int embeddingCalls = model.passageCalls.get();

        send(event);
        var statuses = awaitStatuses(event.documentId(), 2);

        assertThat(statuses).allSatisfy(s -> {
            assertThat(s.outcome()).isEqualTo(DocumentProcessed.Outcome.INDEXED);
            assertThat(s.chunkCount()).isEqualTo(1);
        });
        assertThat(chunkCount(event.documentId())).isEqualTo(1);
        assertThat(model.passageCalls.get()).isEqualTo(embeddingCalls);
    }

    @Test
    void failingEventIsRetriedThenDeadLetteredAndReported() {
        int failuresBefore = model.failures.get();
        DocumentUploaded event = upload("Broken", ConceptEmbeddingModel.FAILURE_MARKER);

        DocumentProcessed status = awaitStatuses(event.documentId(), 1).getFirst();

        assertThat(status.outcome()).isEqualTo(DocumentProcessed.Outcome.FAILED);
        assertThat(model.failures.get() - failuresBefore).as("first attempt plus three retries").isEqualTo(4);
        assertThat(deadLetters(event.documentId())).singleElement()
                .satisfies(dead -> assertThat(json.readValue(dead.value(), DocumentUploaded.class)).isEqualTo(event));
        assertThat(chunkCount(event.documentId())).isZero();
    }

    @Test
    void unreadableEventIsDeadLetteredAndDoesNotBlockLaterOnes() {
        UUID documentId = UUID.randomUUID();
        kafka.send(Topics.DOCUMENT_UPLOADED, documentId.toString(), "{not json").join();

        assertThat(awaitStatuses(documentId, 1).getFirst().outcome()).isEqualTo(DocumentProcessed.Outcome.FAILED);
        assertThat(deadLetters(documentId)).singleElement()
                .satisfies(dead -> assertThat(dead.value()).isEqualTo("{not json"));

        var next = new DocumentUploaded(UUID.randomUUID(), documentId, "Next", "Readable again.", Instant.now());
        send(next);
        assertThat(awaitStatuses(documentId, 2).getLast().outcome()).isEqualTo(DocumentProcessed.Outcome.INDEXED);
    }

    @Test
    void healthIsOpenButSearchIsNot() {
        var anonymous = http.mutate().defaultHeaders(HttpHeaders::clear).build();
        anonymous.get().uri("/actuator/health").exchange().expectStatus().isOk();
        anonymous.get().uri("/api/search?q=x").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void invalidRequestsReturnProblemDetails() {
        for (String query : List.of("q=", "q=x&limit=0", "q=x&language=fr", "")) {
            http.get().uri("/api/search?" + query).exchange()
                    .expectStatus().isBadRequest()
                    .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
        }
    }

    private DocumentUploaded upload(String title, String content) {
        var event = new DocumentUploaded(UUID.randomUUID(), UUID.randomUUID(), title, content, Instant.now());
        send(event);
        return event;
    }

    private void send(DocumentUploaded event) {
        kafka.send(Topics.DOCUMENT_UPLOADED, event.documentId().toString(), json.writeValueAsString(event)).join();
    }

    private List<DocumentProcessed> awaitStatuses(UUID documentId, int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            return records(Topics.DOCUMENT_PROCESSED, documentId).size() >= count;
        });
        return records(Topics.DOCUMENT_PROCESSED, documentId).stream()
                .map(r -> json.readValue(r.value(), DocumentProcessed.class)).toList();
    }

    private List<ConsumerRecord<String, String>> deadLetters(UUID documentId) {
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            return !records(Topics.DOCUMENT_UPLOADED_DLT, documentId).isEmpty();
        });
        return records(Topics.DOCUMENT_UPLOADED_DLT, documentId);
    }

    private List<ConsumerRecord<String, String>> records(String topic, UUID documentId) {
        return received.stream().filter(r -> r.topic().equals(topic) && documentId.toString().equals(r.key())).toList();
    }

    private int chunkCount(UUID documentId) {
        return jdbc.sql("select count(*) from document_chunk where document_id = ?")
                .param(documentId).query(Integer.class).single();
    }

    private JsonNode search(String query, String extra) {
        String body = http.get().uri("/api/search?q={q}" + extra, query).exchange()
                .expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
        return json.readTree(body).get("results");
    }
}
