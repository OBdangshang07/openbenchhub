package io.openbenchhub.auth;

import java.util.Set;

/** Explicit allowlist: new application endpoints do not silently become Agent capabilities. */
public final class AgentPermissions {
    public static final String WRITE = "submissions:write", PUBLISH = "submissions:publish", BENCHMARK = "benchmarks:write", SUITE = "suites:write";
    public static final Set<String> SCOPES = Set.of(WRITE, PUBLISH, BENCHMARK, SUITE);
    private AgentPermissions() {}
    public static boolean permits(Actor actor, String method, String path) {
        if (actor.agentGrantId() == null) return true;
        var scopes = actor.agentScopes();
        if(path.startsWith("/api/v1/image-uploads"))return scopes.contains(WRITE)||scopes.contains(BENCHMARK);
        if(method.equals("GET")&&path.matches("/api/v1/assets/[^/]+/images.*"))return true;
        if(method.equals("GET")&&path.matches("/api/v1/versions/[^/]+/images"))return true;
        if(path.matches("/api/v1/versions/[^/]+/image-key"))return scopes.contains(BENCHMARK);
        if (method.equals("GET")) {
            if(path.matches("/api/v1/model-identities(/[^/]+(/(profile|results|artifacts))?)?"))return true;
            if (Set.of("/api/v1/auth/me", "/api/v1/agent/session", "/api/v1/agent/client", "/api/v1/catalog").contains(path)) return true;
            if (path.matches("/api/v1/versions/[^/]+/(numeric-key|grader/private)")) return scopes.contains(BENCHMARK);
            if (path.equals("/api/v1/me/versions")) return scopes.contains(BENCHMARK);
            if (path.equals("/api/v1/me/submissions")) return scopes.contains(WRITE);
            if (path.equals("/api/v1/me/suites") || path.matches("/api/v1/suites(/[^/]+(/versions)?)?")) return scopes.contains(SUITE);
            return path.matches("/api/v1/(benchmarks(/[^/]+(/versions)?)?|versions/[^/]+(/grader)?|submissions/[^/]+(/evaluations)?|assets/[^/]+/download|assets/mine)")
                || path.matches("/b/[^/]+(/versions/[^/]+(/(agent.md|benchmark.json|result-template.json))?)?");
        }
        if (method.equals("POST")) {
            if (path.equals("/api/v1/auth/logout")) return true;
            if (path.equals("/api/v1/suites") || path.matches("/api/v1/suites/[^/]+/request-review")) return scopes.contains(SUITE);
            // AssetService checks the actual multipart purpose against the appropriate scope.
            if (path.equals("/api/v1/assets")) return scopes.contains(WRITE) || scopes.contains(BENCHMARK);
            if (path.matches("/api/v1/versions/[^/]+/submissions")) return scopes.contains(WRITE);
            if (path.matches("/api/v1/submissions/[^/]+/seal")) return scopes.contains(PUBLISH);
            if (path.matches("/api/v1/submissions/[^/]+/preview-session")) return scopes.contains(WRITE);
            if (path.matches("/api/v1/submissions/[^/]+/hide")) return scopes.contains(WRITE);
            if (path.matches("/api/v1/submissions/[^/]+/restore")) return scopes.contains(PUBLISH);
            if (path.equals("/api/v1/benchmarks") || path.matches("/api/v1/benchmarks/[^/]+/versions") || path.matches("/api/v1/versions/[^/]+/request-review")) return scopes.contains(BENCHMARK);
        }
        if (Set.of("PUT", "DELETE").contains(method) && path.matches("/api/v1/submissions/[^/]+")) return scopes.contains(WRITE);
        return method.equals("PUT") && ((scopes.contains(BENCHMARK) && path.matches("/api/v1/versions/[^/]+(/(numeric-key|grader))?"))
            || (scopes.contains(SUITE) && path.matches("/api/v1/suites/[^/]+")));
    }
}
