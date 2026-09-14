package io.openbenchhub.config;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.Json;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean SecurityFilterChain security(HttpSecurity http, AuthService auth, Json json,
            @Value("${app.cors-origins}") String origins) throws Exception {
        var cors = new CorsConfiguration(); cors.setAllowedOrigins(Arrays.asList(origins.split(",")));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "If-None-Match"));
        cors.setExposedHeaders(List.of("ETag", "Content-Disposition")); cors.setAllowCredentials(false);
        var source = new UrlBasedCorsConfigurationSource(); source.registerCorsConfiguration("/api/**", cors);
        http.cors(c -> c.configurationSource(source)).csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c -> c.disable()).httpBasic(c -> c.disable()).formLogin(c -> c.disable())
            .authorizeHttpRequests(a -> a
                .requestMatchers("/error", "/actuator/health", "/v3/api-docs/**", "/docs", "/swagger-ui/**").permitAll()
                .requestMatchers("/internal/worker/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/versions/*/numeric-key", "/api/v1/versions/*/grader/private").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/catalog", "/api/v1/collections/**", "/api/v1/models", "/api/v1/harnesses", "/api/v1/suites/**", "/api/v1/benchmarks/**", "/api/v1/versions/**", "/api/v1/submissions/**", "/api/v1/assets/*/download", "/b/**", "/internal/preview/**").permitAll()
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> error(res, 401, "UNAUTHENTICATED", json))
                .accessDeniedHandler((req, res, ex) -> error(res, 403, "FORBIDDEN", json)))
            .addFilterBefore(new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
                    String header = req.getHeader("Authorization");
                    if (header != null) {
                        if (!header.startsWith("Bearer ") || header.length() > 256) { error(res, 401, "INVALID_TOKEN", json); return; }
                        Actor actor = auth.authenticate(header.substring(7));
                        if (actor == null) { error(res, 401, "INVALID_TOKEN", json); return; }
                        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of(new SimpleGrantedAuthority("ROLE_" + actor.role()))));
                    }
                    chain.doFilter(req, res);
                }
            }, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
    private static void error(HttpServletResponse response, int status, String code, Json json) throws IOException {
        response.setStatus(status); response.setContentType("application/json");
        response.getWriter().write(json.write(Map.of("code", code, "message", "Authentication or authorization failed", "fields", Map.of(), "requestId", UUID.randomUUID().toString(), "timestamp", java.time.Instant.now().toString())));
    }
    @Bean ApplicationRunner bootstrap(AuthService auth, @Value("${app.bootstrap-admin-login}") String login,
            @Value("${app.bootstrap-admin-password}") String password, @Value("${app.preview-key}") String previewKey,
            @Value("${app.public-base-url}") String apiUrl, @Value("${app.preview-base-url}") String previewUrl) {
        return args -> {
            if (previewKey.length() < 32) throw new IllegalStateException("PREVIEW_KEY must contain at least 32 characters");
            var api = java.net.URI.create(apiUrl); var preview = java.net.URI.create(previewUrl);
            if (api.getHost() == null || preview.getHost() == null || api.getUserInfo() != null || preview.getUserInfo() != null)
                throw new IllegalStateException("API and preview must be HTTP(S) origins without credentials");
            for (var uri : List.of(api, preview)) {
                boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
                if (!(uri.getScheme().equals("https") || (local && uri.getScheme().equals("http"))))
                    throw new IllegalStateException("Non-local public origins require HTTPS");
                if (!(uri.getPath().isEmpty() || uri.getPath().equals("/")) || uri.getQuery() != null || uri.getFragment() != null)
                    throw new IllegalStateException("Public base URLs must not include paths, query strings or fragments");
            }
            int apiPort = api.getPort() >= 0 ? api.getPort() : api.getScheme().equals("https") ? 443 : 80;
            int previewPort = preview.getPort() >= 0 ? preview.getPort() : preview.getScheme().equals("https") ? 443 : 80;
            if (api.getScheme().equals(preview.getScheme()) && api.getHost().equalsIgnoreCase(preview.getHost()) && apiPort == previewPort)
                throw new IllegalStateException("Preview must use a different origin from the API");
            auth.bootstrap(login, password);
        };
    }
    @Bean OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("OpenBenchHub API").version("0.1.0")
            .description("Community benchmark registry. Public reads are anonymous; mutations require a Bearer token. Scores do not verify model provenance."))
            .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")))
            .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
    @Bean org.springdoc.core.customizers.OpenApiCustomizer operationSecurity() {
        return api -> api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            boolean anonymous = method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET &&
                (path.equals("/api/v1/catalog") || path.startsWith("/api/v1/collections") || path.equals("/api/v1/models") || path.equals("/api/v1/harnesses") || path.startsWith("/api/v1/suites") || path.startsWith("/b/") || path.startsWith("/api/v1/benchmarks") ||
                 path.startsWith("/api/v1/submissions") || path.startsWith("/api/v1/versions") || path.matches("/api/v1/assets/[^/]+/download")) &&
                 !path.endsWith("/numeric-key") && !path.endsWith("/grader/private");
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.POST &&
                (path.equals("/api/v1/auth/register") || path.equals("/api/v1/auth/login"));
            operation.setSecurity(anonymous ? List.of() : List.of(new SecurityRequirement().addList("bearerAuth")));
        }));
    }
}
