package dev.bilingualsearch.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.bilingualsearch.security.TestIdentityProvider;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Who may use the document API. Tokens are real and verified; the layers below the controller are not needed. */
@WebMvcTest(DocumentController.class)
@Import(SecurityConfig.class)
class DocumentAccessTest {

    private static final TestIdentityProvider IDENTITY = new TestIdentityProvider();

    @Autowired MockMvcTester mvc;
    @MockitoBean DocumentService service;
    @MockitoBean DocumentRepository documents;

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) {
        IDENTITY.register(registry);
    }

    @Test
    void withoutTokenNothingIsAccepted() {
        for (MvcTestResult result : new MvcTestResult[] {upload(null), status(null)}) {
            assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED)
                    .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .containsHeader(HttpHeaders.WWW_AUTHENTICATE);
        }
        verifyNoInteractions(service, documents);
    }

    @Test
    void readerMayNeitherUploadNorReadTheStatus() {
        for (MvcTestResult result : new MvcTestResult[] {
                upload(IDENTITY.bearer("reader")), status(IDENTITY.bearer("reader"))}) {
            assertThat(result).hasStatus(HttpStatus.FORBIDDEN)
                    .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .bodyJson().extractingPath("$.status").isEqualTo(403);
        }
        verifyNoInteractions(service, documents);
    }

    @Test
    void adminMayUploadAndReadTheStatus() {
        when(service.submit(any())).thenReturn(UUID.randomUUID());
        assertThat(upload(IDENTITY.bearer("admin"))).hasStatus(HttpStatus.ACCEPTED);
        // Past the security rules: the mocked repository knows no documents.
        assertThat(status(IDENTITY.bearer("admin"))).hasStatus(HttpStatus.NOT_FOUND);
    }

    private MvcTestResult upload(String authorization) {
        var request = mvc.post().uri("/api/documents").multipart()
                .file(new MockMultipartFile("file", "a.txt", "text/plain", "Text".getBytes(StandardCharsets.UTF_8)));
        return (authorization == null ? request : request.header(HttpHeaders.AUTHORIZATION, authorization)).exchange();
    }

    private MvcTestResult status(String authorization) {
        var request = mvc.get().uri("/api/documents/" + UUID.randomUUID());
        return (authorization == null ? request : request.header(HttpHeaders.AUTHORIZATION, authorization)).exchange();
    }
}
