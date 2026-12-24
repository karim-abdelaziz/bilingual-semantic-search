package dev.bilingualsearch.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** What both services have in common as OAuth2 resource servers. Each service keeps its own access rules. */
public final class ApiSecurity {

    public static final String ADMIN = "admin";
    public static final String READER = "reader";

    private ApiSecurity() {
    }

    /**
     * Stateless JWT authentication with Keycloak realm roles. Rejected requests go through the given resolver, so 401
     * and 403 get the same problem details as every other error, next to the usual WWW-Authenticate header.
     */
    public static HttpSecurity bearerTokens(HttpSecurity http, HandlerExceptionResolver errors) {
        var unauthorized = new BearerTokenAuthenticationEntryPoint();
        var forbidden = new BearerTokenAccessDeniedHandler();
        var authentication = new JwtAuthenticationConverter();
        authentication.setJwtGrantedAuthoritiesConverter(ApiSecurity::realmRoles);

        return http
                // There is no session and no cookie, so there is nothing for a forged request to abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(authentication))
                        .authenticationEntryPoint((request, response, e) -> {
                            unauthorized.commence(request, response, e);
                            errors.resolveException(request, response, null,
                                    problem(HttpStatus.UNAUTHORIZED, "A valid bearer token is required", e));
                        })
                        .accessDeniedHandler((request, response, e) -> {
                            forbidden.handle(request, response, e);
                            errors.resolveException(request, response, null,
                                    problem(HttpStatus.FORBIDDEN, "Your role does not allow this", e));
                        }));
    }

    private static ErrorResponseException problem(HttpStatus status, String detail, Exception cause) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), cause);
    }

    /** Keycloak puts realm roles in {@code realm_access.roles}, where Spring Security does not look by default. */
    static Collection<GrantedAuthority> realmRoles(Jwt jwt) {
        if (jwt.getClaim("realm_access") instanceof Map<?, ?> access && access.get("roles") instanceof Collection<?> roles) {
            return roles.stream().<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        }
        return List.of();
    }
}
