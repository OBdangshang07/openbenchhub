package io.openbenchhub.benchmark;

import java.net.URI;
import java.util.Comparator;
import io.openbenchhub.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

/** Minimal server-rendered protocol fallback. The product UI is owned by the frontend project. */
@RestController @RequestMapping("/b")
public class ProtocolController {
    private final BenchmarkService service;
    private final ObjectMapper mapper;
    public ProtocolController(BenchmarkService service, ObjectMapper mapper) { this.service = service; this.mapper = mapper; }
    @GetMapping("/{slug}/versions/{number}/result-template.json")
    public ObjectNode template(@PathVariable String slug, @PathVariable String number) {
        var version = service.published(slug, number); var spec = service.spec(version);
        if (spec.kind() == BenchmarkSpec.Kind.EXTERNAL_INDEX) throw ApiException.bad("External index entries do not accept local results");
        var result = mapper.createObjectNode(); result.put("schema", "openbenchhub/result/v1");
        result.put("versionId", version.id); result.put("manifestHash", version.manifestHash);
        var run = result.putObject("run");
        for (String field : new String[]{"model", "provider", "harness", "harnessVersion", "reasoningEffort", "attempts", "humanEdited", "networkUsed", "durationSeconds", "totalTokens", "notes"}) run.putNull(field);
        if (spec.output().kind() == BenchmarkSpec.OutputKind.TEXT) result.put("textContent", "");
        else result.putNull("artifactPath");
        return result;
    }
    @GetMapping("/{slug}") public ResponseEntity<Void> latest(@PathVariable String slug) {
        var latest = service.history(slug, null).stream().max(Comparator.comparing(BenchmarkService.VersionView::publishedAt).thenComparing(BenchmarkService.VersionView::id)).orElseThrow(ApiException::missing);
        return ResponseEntity.status(302).location(URI.create(latest.fixedUrl())).cacheControl(CacheControl.noCache()).build();
    }
    @GetMapping(value = "/{slug}/versions/{number}/benchmark.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> manifest(@PathVariable String slug, @PathVariable String number) {
        var version = service.published(slug, number);
        return ResponseEntity.ok().eTag(version.manifestHash).cacheControl(CacheControl.noCache()).body(version.manifestJson);
    }
    @GetMapping(value = "/{slug}/versions/{number}/agent.md", produces = "text/markdown;charset=UTF-8")
    public ResponseEntity<String> agent(@PathVariable String slug, @PathVariable String number) {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(service.agentInstructions(service.published(slug, number)));
    }
    @GetMapping(value = "/{slug}/versions/{number}", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> page(@PathVariable String slug, @PathVariable String number) {
        var version = service.published(slug, number); var spec = service.spec(version);
        String html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            + "<title>" + escape(spec.title()) + " — OpenBenchHub</title>"
            + "<link rel=\"alternate\" type=\"application/json\" href=\"" + escape(number) + "/benchmark.json\">"
            + "<style>body{font:17px/1.6 system-ui;max-width:900px;margin:48px auto;padding:0 24px}pre{white-space:pre-wrap;overflow-wrap:anywhere}</style></head><body>"
            + "<h1>" + escape(spec.title()) + "</h1><p>" + escape(slug + "@" + number) + " · " + spec.category() + " · " + spec.kind() + "</p>"
            + "<p>" + escape(spec.summary()) + "</p><p><a href=\"" + escape(number) + "/agent.md\">Agent instructions</a> · <a href=\"" + escape(number) + "/benchmark.json\">Immutable manifest</a></p>"
            + "<pre>" + escape(service.agentInstructions(version)) + "</pre></body></html>";
        return ResponseEntity.ok().header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
            .cacheControl(CacheControl.noCache()).body(html);
    }
    private static String escape(String input) { return HtmlUtils.htmlEscape(input); }
}
