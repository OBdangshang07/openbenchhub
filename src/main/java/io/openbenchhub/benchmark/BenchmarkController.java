package io.openbenchhub.benchmark;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class BenchmarkController {
    private final BenchmarkService service; private final RequestLimits limits; private final EntityManager em;
    public BenchmarkController(BenchmarkService service, RequestLimits limits, EntityManager em) { this.service = service; this.limits = limits; this.em = em; }
    public record Capability(boolean enabled, String explanation) {}
    public record Catalog(List<BenchmarkSpec.Category> categories, List<BenchmarkSpec.Kind> kinds,
        List<BenchmarkSpec.OutputKind> outputKinds, List<BenchmarkSpec.EvaluationMode> evaluationModes,
        Map<String, Capability> capabilities, String benchmarkSchema, String resultSchema) {}
    @GetMapping("/catalog") public Catalog catalog() {
        return new Catalog(List.of(BenchmarkSpec.Category.values()), List.of(BenchmarkSpec.Kind.values()),
            List.of(BenchmarkSpec.OutputKind.values()), List.of(BenchmarkSpec.EvaluationMode.values()), Map.of(
            "staticPreview", new Capability(true, "HTML or ZIP with index.html; isolated origin, opaque sandbox and restrictive CSP"),
            "humanPairwise", new Capability(true, "Same-version community comparisons; no model strength inference"),
            "humanRubric", new Capability(true, "Administrator review with criterion evidence"),
            "numericExact", new Capability(true, "Scalar decimal answers with private answer key and published tolerance"),
            "codeExecution", new Capability(false, "NOT_IMPLEMENTED: isolated Linux worker and hidden test runner required"),
            "controlledModelRuns", new Capability(false, "NOT_IMPLEMENTED: provider adapters and controlled-run policy required"),
            "officialLeaderboards", new Capability(false, "NOT_IMPLEMENTED: fixed suites and verified run provenance required")),
            "openbenchhub/benchmark/v1", "openbenchhub/result/v1");
    }
    @GetMapping("/benchmarks") public PageResult<BenchmarkService.Card> list(
        @RequestParam(required = false) String category, @RequestParam(defaultValue = "") String q,
        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) { return service.catalog(category, q, page, size); }
    @PostMapping("/benchmarks") @ResponseStatus(HttpStatus.CREATED)
    public BenchmarkService.VersionView create(@AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.CreateInput input) {
        limits.check("create-benchmark:" + actor.id(), 20); return service.create(actor, input);
    }
    @PostMapping("/benchmarks/{slug}/versions") @ResponseStatus(HttpStatus.CREATED)
    public BenchmarkService.VersionView add(@AuthenticationPrincipal Actor actor, @PathVariable String slug, @Valid @RequestBody BenchmarkService.VersionInput input) {
        limits.check("create-version:" + actor.id(), 30); return service.add(actor, slug, input);
    }
    @GetMapping("/benchmarks/{slug}/versions") public List<BenchmarkService.VersionView> history(@PathVariable String slug, @AuthenticationPrincipal Actor actor) { return service.history(slug, actor); }
    @GetMapping("/versions/{id}") public BenchmarkService.VersionView detail(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.detail(id, actor); }
    @PutMapping("/versions/{id}") public BenchmarkService.VersionView update(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.UpdateInput input) { return service.update(actor, id, input); }
    @PutMapping("/versions/{id}/numeric-key") public BenchmarkService.VersionView key(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.NumericKey input) { return service.setNumericKey(actor, id, input); }
    @GetMapping("/versions/{id}/numeric-key") public BenchmarkService.NumericKey privateKey(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.privateNumericKey(actor, id); }
    @PostMapping("/versions/{id}/request-review") public BenchmarkService.VersionView requestReview(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.requestReview(actor, id); }
    @GetMapping("/me/versions") public List<BenchmarkService.VersionView> mine(@AuthenticationPrincipal Actor actor) { return service.mine(actor); }
    @PutMapping("/benchmarks/{slug}/bookmark") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void bookmark(@PathVariable String slug, @AuthenticationPrincipal Actor actor) { service.bookmark(actor, slug, true); }
    @DeleteMapping("/benchmarks/{slug}/bookmark") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unbookmark(@PathVariable String slug, @AuthenticationPrincipal Actor actor) { service.bookmark(actor, slug, false); }
    @GetMapping("/me/bookmarks") public List<String> bookmarks(@AuthenticationPrincipal Actor actor) { return service.bookmarks(actor); }
    @GetMapping("/admin/reviews") public List<BenchmarkService.VersionView> pending(@AuthenticationPrincipal Actor actor) { return service.pending(actor); }
    @PostMapping("/admin/versions/{id}/review") public BenchmarkService.VersionView review(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.ReviewInput input) { return service.review(actor, id, input); }
    @PostMapping("/admin/versions/{id}/withdraw") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.Note input) { service.withdraw(actor, id, input.note()); }
    @GetMapping("/admin/audit") public List<AuditEvent> audit(@RequestParam(defaultValue = "0") int page) {
        if (page < 0 || page > 10000) throw ApiException.bad("Invalid page");
        return em.createQuery("select e from AuditEvent e order by e.createdAt desc", AuditEvent.class).setFirstResult(page * 50).setMaxResults(50).getResultList();
    }
}
