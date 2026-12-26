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
    @Bean SecurityFilterChain security(HttpSecurity http, AuthService auth, Json json,AdministrativeAccess administrativeAccess,io.openbenchhub.storage.UploadAdmission uploadAdmission,RequestLimits limits,
            @Value("${app.security.auth-global-per-quarter-hour:600}")int globalAuthLimit,
            @Value("${app.cors-origins}") String origins,@Value("${app.public-base-url}") String base,
            @Value("${app.frontend-base-url}") String frontend,@Value("${app.preview-base-url}") String preview) throws Exception {
        Set<String> trusted=new HashSet<>(Arrays.asList(origins.split(",")));trusted.add(base);trusted.add(frontend);trusted.remove(preview);trusted.remove("*");
        var cors = new CorsConfiguration(); cors.setAllowedOrigins(Arrays.asList(origins.split(",")));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedOrigins(new ArrayList<>(trusted));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "If-None-Match", "X-OBH-Browser"));
        cors.setExposedHeaders(List.of("ETag", "Content-Disposition", "Retry-After")); cors.setAllowCredentials(true);
        var source = new UrlBasedCorsConfigurationSource(); source.registerCorsConfiguration("/api/**", cors);
        http.cors(c -> c.configurationSource(source)).csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c -> c.disable()).httpBasic(c -> c.disable()).formLogin(c -> c.disable())
            .authorizeHttpRequests(a -> a
                .requestMatchers("/error", "/actuator/health", "/v3/api-docs/**", "/docs", "/swagger-ui/**").permitAll()
                .requestMatchers("/internal/worker/**").permitAll()
                .requestMatchers(HttpMethod.GET,"/public-page/**","/sitemap.xml","/robots.txt").permitAll()
                .requestMatchers(HttpMethod.HEAD,"/public-page/**","/sitemap.xml","/robots.txt").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/v1/auth/browser/login","/api/v1/auth/browser/register","/api/v1/auth/browser/logout","/api/v1/auth/recovery/request","/api/v1/auth/recovery/reset").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/v1/auth/recovery/capabilities","/api/v1/auth/registration/capabilities","/api/v1/auth/browser/email-code/capabilities").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/v1/auth/browser/email-code/request","/api/v1/auth/browser/email-code/login").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/agent/device", "/api/v1/agent/device/token").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/agent/client", "/agent.md", "/agent/client.zip").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/versions/*/numeric-key", "/api/v1/versions/*/image-key", "/api/v1/versions/*/grader/private").authenticated()
                .requestMatchers(HttpMethod.GET,"/api/v1/image-uploads/capabilities","/api/v1/assets/*/images/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/catalog", "/api/v1/collections/**", "/api/v1/models", "/api/v1/harnesses", "/api/v1/suites/**", "/api/v1/benchmarks/**", "/api/v1/versions/**", "/api/v1/submissions/**", "/api/v1/assets/*/download", "/b/**", "/internal/preview/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/rankings/**", "/api/v1/model-identities/**").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/v1/engagement/**","/api/v1/releases/**").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/v1/engagement/*/*/view").permitAll()
                .requestMatchers("/api/v1/admin/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                .anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> error(res, 401, "UNAUTHENTICATED", json))
                .accessDeniedHandler((req, res, ex) -> error(res, 403, "FORBIDDEN", json)))
            .addFilterBefore(new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
                    String header = req.getHeader("Authorization");
                    String cookie=BrowserAuthController.cookie(req,base.startsWith("https://"));
                    boolean mutation=!Set.of("GET","HEAD","OPTIONS").contains(req.getMethod());
                    boolean anonymousView=req.getRequestURI().matches("/api/v1/engagement/[^/]+/[^/]+/view") && header==null;
                    if(mutation && (anonymousView || req.getRequestURI().startsWith("/api/v1/auth/browser/") || header==null && cookie!=null)) {
                        if(!trusted.contains(req.getHeader("Origin")) || !"1".equals(req.getHeader("X-OBH-Browser"))) {error(res,403,"BROWSER_ORIGIN_DENIED",json);return;}
                    }
                    if(header==null && cookie!=null) {
                        Actor actor=auth.authenticate(cookie);
                        if(actor!=null) {
                            res.setHeader("Cache-Control","no-store");
                            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,null,List.of(new SimpleGrantedAuthority("ROLE_"+actor.role()))));
                        }
                    }
                    if (header != null) {
                        if (!header.startsWith("Bearer ") || header.length() > 256) { error(res, 401, "INVALID_TOKEN", json); return; }
                        Actor actor = auth.authenticate(header.substring(7));
                        if (actor == null) { error(res, 401, "INVALID_TOKEN", json); return; }
                        if (!AgentPermissions.permits(actor, req.getMethod(), req.getRequestURI().substring(req.getContextPath().length()))) { error(res, 403, "AGENT_SCOPE_DENIED", json); return; }
                        if (actor.agentGrantId() != null) res.setHeader("Cache-Control", "no-store");
                        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of(new SimpleGrantedAuthority("ROLE_" + actor.role()))));
                    }
                    var authentication=SecurityContextHolder.getContext().getAuthentication();
                    Actor current=authentication!=null&&authentication.getPrincipal() instanceof Actor a?a:null;
                    try {
                        if(globalAuthLimit>0&&mutation&&Set.of("/api/v1/auth/login","/api/v1/auth/browser/login","/api/v1/auth/register","/api/v1/auth/browser/register","/api/v1/agent/device","/api/v1/auth/browser/email-code/request","/api/v1/auth/browser/email-code/login","/api/v1/auth/recovery/request").contains(req.getRequestURI()))limits.check("ingress-auth-global",globalAuthLimit);
                        if(mutation&&req.getRequestURI().startsWith("/api/v1/admin/")&&current!=null)administrativeAccess.require(current,req);
                        try(var admission=uploadAdmission.acquire(current,req)){chain.doFilter(req,res);}
                    }catch(io.openbenchhub.common.ApiException ex){
                        if(res.isCommitted())throw ex;
                        res.setStatus(ex.status.value());res.setContentType("application/json");res.setCharacterEncoding("UTF-8");res.setHeader("Cache-Control","no-store");
                        if(ex.retryAfterSeconds!=null)res.setHeader("Retry-After",Long.toString(ex.retryAfterSeconds));
                        res.getWriter().write(json.write(Map.of("code",ex.code,"message",ex.getMessage(),"fields",Map.of(),"requestId",UUID.randomUUID().toString(),"timestamp",java.time.Instant.now().toString())));
                    }
                }
            }, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
    private static void error(HttpServletResponse response, int status, String code, Json json) throws IOException {
        response.setStatus(status); response.setContentType("application/json");response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.write(Map.of("code", code, "message", "Authentication or authorization failed", "fields", Map.of(), "requestId", UUID.randomUUID().toString(), "timestamp", java.time.Instant.now().toString())));
    }
    @Bean ApplicationRunner bootstrap(AuthService auth, @Value("${app.bootstrap-admin-login}") String login,
            @Value("${app.bootstrap-admin-password}") String password, @Value("${app.preview-key}") String previewKey,
            @Value("${app.public-base-url}") String apiUrl, @Value("${app.preview-base-url}") String previewUrl,
            @Value("${app.frontend-base-url}") String frontendUrl) {
        return args -> {
            if (previewKey.length() < 32) throw new IllegalStateException("PREVIEW_KEY must contain at least 32 characters");
            var api = java.net.URI.create(apiUrl); var preview = java.net.URI.create(previewUrl);
            if (api.getHost() == null || preview.getHost() == null || api.getUserInfo() != null || preview.getUserInfo() != null)
                throw new IllegalStateException("API and preview must be HTTP(S) origins without credentials");
            for (var uri : List.of(api, preview, java.net.URI.create(frontendUrl))) {
                if (uri.getHost() == null || uri.getUserInfo() != null) throw new IllegalStateException("Frontend URL must be an HTTP(S) origin without credentials");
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
            var frontend = java.net.URI.create(frontendUrl);
            int frontendPort = frontend.getPort() >= 0 ? frontend.getPort() : frontend.getScheme().equals("https") ? 443 : 80;
            if (frontend.getScheme().equals(preview.getScheme()) && frontend.getHost().equalsIgnoreCase(preview.getHost()) && frontendPort == previewPort)
                throw new IllegalStateException("Preview must use a different origin from the frontend");
            auth.bootstrap(login, password);
        };
    }
    @Bean OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("OpenBenchHub API").version("1.2.2")
            .description("Community benchmark registry. Public reads are anonymous; mutations require a Bearer token. Scores do not verify model provenance."))
            .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer"))
                .addSecuritySchemes("browserCookie",new SecurityScheme().type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE).name("__Host-obh_session").description("Browser session; unsafe requests also require a trusted Origin and X-OBH-Browser: 1. Local HTTP uses obh_session.")))
            .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
    @Bean org.springdoc.core.customizers.OpenApiCustomizer operationSecurity() {
        return api -> api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            boolean anonymous = method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET &&
                (path.equals("/api/v1/catalog") || path.startsWith("/api/v1/collections") || path.equals("/api/v1/models") || path.equals("/api/v1/harnesses") || path.startsWith("/api/v1/suites") || path.startsWith("/b/") || path.startsWith("/api/v1/benchmarks") ||
                 path.startsWith("/api/v1/submissions") || path.startsWith("/api/v1/versions") || path.matches("/api/v1/assets/[^/]+/download")) &&
                 !path.endsWith("/numeric-key") && !path.endsWith("/image-key") && !path.endsWith("/grader/private");
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET && (path.equals("/api/v1/image-uploads/capabilities")||path.matches("/api/v1/assets/[^/]+/images.*"));
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET && (path.startsWith("/api/v1/rankings/") || path.startsWith("/api/v1/model-identities"));
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET && (path.startsWith("/api/v1/engagement/") || path.startsWith("/api/v1/releases"));
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.POST && path.matches("/api/v1/engagement/[^/]+/[^/]+/view");
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.POST &&
                (path.equals("/api/v1/auth/register") || path.equals("/api/v1/auth/login") || path.equals("/api/v1/agent/device") || path.equals("/api/v1/agent/device/token"));
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET && Set.of("/api/v1/agent/client", "/agent.md", "/agent/client.zip").contains(path);
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.POST && Set.of("/api/v1/auth/browser/login","/api/v1/auth/browser/register","/api/v1/auth/browser/logout","/api/v1/auth/recovery/request","/api/v1/auth/recovery/reset","/api/v1/auth/browser/email-code/request","/api/v1/auth/browser/email-code/login").contains(path);
            anonymous |= method == io.swagger.v3.oas.models.PathItem.HttpMethod.GET && (Set.of("/api/v1/auth/recovery/capabilities","/api/v1/auth/browser/email-code/capabilities","/robots.txt","/sitemap.xml").contains(path)||path.startsWith("/public-page/"));
            operation.setSecurity(anonymous ? List.of() : List.of(new SecurityRequirement().addList("bearerAuth"),new SecurityRequirement().addList("browserCookie")));
        }));
    }
}
