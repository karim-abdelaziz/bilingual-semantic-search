package dev.bilingualsearch.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.bilingualsearch.events.DocumentProcessed;
import dev.bilingualsearch.events.DocumentUploaded;
import dev.bilingualsearch.events.Topics;
import dev.bilingualsearch.security.TestIdentityProvider;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "outbox.poll-interval=100ms")
@AutoConfigureRestTestClient
class DocumentUploadIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(org.testcontainers.utility.DockerImageName
            .parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres"));

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    private static final TestIdentityProvider IDENTITY = new TestIdentityProvider();

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) {
        IDENTITY.register(registry);
    }

    @Autowired RestTestClient http;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired KafkaTemplate<String, String> kafka;

    @BeforeEach
    void signIn() {
        http = http.mutate().defaultHeader(HttpHeaders.AUTHORIZATION, IDENTITY.bearer("admin")).build();
    }

    @Test
    void healthIsOpenButDocumentsAreNot() {
        var anonymous = http.mutate().defaultHeaders(HttpHeaders::clear).build();
        anonymous.get().uri("/actuator/health").exchange().expectStatus().isOk();
        anonymous.get().uri("/api/documents/" + UUID.randomUUID()).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void uploadIsAcceptedPublishedOnceAndEmptiesTheOutbox() {
        UUID id = upload("bees.md", "# Bees\nالنحل makes honey.");
        assertThat(get(id).get("status").asString()).isEqualTo("PENDING");

        List<DocumentUploaded> events = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "group.id", UUID.randomUUID().toString(), "auto.offset.reset", "earliest"),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.DOCUMENT_UPLOADED));
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (id.toString().equals(r.key())) {
                        events.add(json.readValue(r.value(), DocumentUploaded.class));
                    }
                });
                return !events.isEmpty();
            });
        }
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.documentId()).isEqualTo(id);
            assertThat(event.title()).isEqualTo("Bees");
            assertThat(event.content()).contains("النحل makes honey.");
        });
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(jdbc.sql("select count(*) from outbox_event").query(Integer.class).single()).isZero());
    }

    @Test
    void statusFollowsTheProcessedEventsAndIndexedIsFinal() {
        UUID id = upload("a.txt", "Some text.");

        report(DocumentProcessed.failed(id, "Broken"));
        awaitStatus(id, "FAILED");
        assertThat(get(id).get("failureReason").asString()).isEqualTo("Broken");

        // A replayed dead letter can succeed later, but a late failure must not hide the success.
        report(DocumentProcessed.indexed(id, 3));
        awaitStatus(id, "INDEXED");
        report(DocumentProcessed.failed(id, "Late"));
        UUID other = upload("b.txt", "Same partition not guaranteed, so wait for our own marker.");
        report(DocumentProcessed.indexed(other, 1));
        awaitStatus(other, "INDEXED");
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> "INDEXED".equals(get(id).get("status").asString()));
        assertThat(get(id).get("chunkCount").asInt()).isEqualTo(3);
    }

    @Test
    void errorsAreProblemDetails() {
        http.get().uri("/api/documents/" + UUID.randomUUID()).exchange()
                .expectStatus().isNotFound().expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
        http.get().uri("/api/documents/not-a-uuid").exchange()
                .expectStatus().isBadRequest().expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
        post("a.pdf", "x").expectStatus().isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
        post("big.txt", "x".repeat(300 * 1024)).expectStatus().isEqualTo(HttpStatus.CONTENT_TOO_LARGE)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    private UUID upload(String filename, String content) {
        String body = post(filename, content).expectStatus().isAccepted()
                .expectBody(String.class).returnResult().getResponseBody();
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private RestTestClient.ResponseSpec post(String filename, String content) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        return http.post().uri("/api/documents").contentType(MediaType.MULTIPART_FORM_DATA).body(form).exchange();
    }

    private JsonNode get(UUID id) {
        return json.readTree(http.get().uri("/api/documents/" + id).exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody());
    }

    private void report(DocumentProcessed event) {
        kafka.send(Topics.DOCUMENT_PROCESSED, event.documentId().toString(), json.writeValueAsString(event)).join();
    }

    private void awaitStatus(UUID id, String status) {
        await().atMost(Duration.ofSeconds(20)).until(() -> status.equals(get(id).get("status").asString()));
    }
}
