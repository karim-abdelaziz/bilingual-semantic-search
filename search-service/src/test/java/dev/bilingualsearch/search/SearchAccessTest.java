package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import dev.bilingualsearch.security.TestIdentityProvider;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Who may search, and which tokens are refused. Tokens are real and verified; the search itself is mocked. */
@WebMvcTest(SearchController.class)
@Import(SecurityConfig.class)
class SearchAccessTest {

    private static final TestIdentityProvider IDENTITY = new TestIdentityProvider();
    private static final Map<String, Object> READER = Map.of("roles", List.of("reader"));

    @Autowired MockMvcTester mvc;
    @MockitoBean SearchService service;

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) {
        IDENTITY.register(registry);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reader", "admin"})
    void readerAndAdminMaySearch(String role) {
        assertThat(mvc.get().uri("/api/search?q=bees").header(HttpHeaders.AUTHORIZATION, IDENTITY.bearer(role)))
                .hasStatusOk();
    }

    @Test
    void withoutTokenIsUnauthorized() {
        assertThat(mvc.get().uri("/api/search?q=bees"))
                .hasStatus(HttpStatus.UNAUTHORIZED)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .containsHeader(HttpHeaders.WWW_AUTHENTICATE)
                .bodyJson().extractingPath("$.status").isEqualTo(401);
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @MethodSource
    void withoutSuitableRoleIsForbidden(String authorization) {
        assertThat(mvc.get().uri("/api/search?q=bees").header(HttpHeaders.AUTHORIZATION, authorization))
                .hasStatus(HttpStatus.FORBIDDEN)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        verifyNoInteractions(service);
    }

    static Stream<Named<String>> withoutSuitableRoleIsForbidden() {
        return Stream.of(
                Named.of("another role", IDENTITY.bearer("offline_access")),
                Named.of("no role claim", IDENTITY.bearer(claims -> { })));
    }

    @ParameterizedTest
    @MethodSource
    void unacceptableTokensAreUnauthorized(String authorization) {
        assertThat(mvc.get().uri("/api/search?q=bees").header(HttpHeaders.AUTHORIZATION, authorization))
                .hasStatus(HttpStatus.UNAUTHORIZED)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        verifyNoInteractions(service);
    }

    static Stream<Named<String>> unacceptableTokensAreUnauthorized() {
        return Stream.of(
                Named.of("expired", IDENTITY.bearer(claims -> claims.claim("realm_access", READER)
                        .expirationTime(Date.from(Instant.now().minusSeconds(120))))),
                Named.of("another issuer", IDENTITY.bearer(claims -> claims.claim("realm_access", READER)
                        .issuer("http://localhost/realms/other"))),
                Named.of("another audience", IDENTITY.bearer(claims -> claims.claim("realm_access", READER)
                        .audience("another-api"))),
                Named.of("not a token", "Bearer nonsense"));
    }
}
