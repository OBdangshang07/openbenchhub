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
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.storage.ImageUploadService images;
    private final io.openbenchhub.execution.ExecutionService execution; private final io.openbenchhub.controlled.ProviderClient provider;
    private final BenchmarkService service; private final RequestLimits limits; private final EntityManager em; private final WriteReceipts receipts;
    public BenchmarkController(BenchmarkService service, RequestLimits limits, EntityManager em, io.openbenchhub.execution.ExecutionService execution, io.openbenchhub.controlled.ProviderClient provider, WriteReceipts receipts) { this.execution=execution;this.provider=provider;this.service = service; this.limits = limits; this.em = em; this.receipts=receipts; }
    public record Capability(boolean enabled, String explanation) {}
    public record Catalog(List<BenchmarkSpec.Category> categories, List<BenchmarkSpec.Kind> kinds,
        List<BenchmarkSpec.OutputKind> outputKinds, List<BenchmarkSpec.EvaluationMode> evaluationModes,
        Map<String, Capability> capabilities, String benchmarkSchema, String resultSchema) {}
    @GetMapping("/catalog") public Catalog catalog() {
        return new Catalog(List.of(BenchmarkSpec.Category.values()), List.of(BenchmarkSpec.Kind.values()),
            List.of(BenchmarkSpec.OutputKind.values()), List.of(BenchmarkSpec.EvaluationMode.values()), capabilities(),
            "openbenchhub/benchmark/v1", "openbenchhub/result/v1");
    }
    private Map<String,Capability> capabilities() {
        return Map.ofEntries(
            Map.entry("imageSets",new Capability(images.capabilities().enabled(),"Resumable image sets; originals preserved; bounded isolated image processor")),
            Map.entry("multimodalProvider",new Capability(false,"Use your own Agent; platform vision and image-generation providers are not configured")),
            Map.entry("staticPreview",new Capability(true,"Separate origin; sandboxed static HTML and ZIP")),
            Map.entry("humanPairwise",new Capability(true,"Same-version community artifact votes")),
            Map.entry("humanRubric",new Capability(true,"Assigned reviewer or admin; append-only corrections")),
            Map.entry("numericExact",new Capability(true,"Private scalar answer; published tolerance")),
            Map.entry("structuredMath",new Capability(true,"Decimal, exact rational and string answers; explicit units")),
            Map.entry("researchEvidence",new Capability(true,"Frozen claims and sources; human citation verification")),
            Map.entry("codeExecution",new Capability(execution.online(),execution.online()?"Isolated worker is online":"WORKER_OFFLINE: queue implemented; deploy a dedicated runsc worker")),
            Map.entry("controlledModelRuns",new Capability(provider.enabled(),provider.enabled()?"Admin-only single response harness; no tools":"PROVIDER_NOT_CONFIGURED: configure deployment credentials")),
            Map.entry("auxiliaryJudge",new Capability(provider.enabled(),"Advisory text only; no official scores")),
            Map.entry("officialLeaderboards",new Capability(true,"Fixed suites, controlled runs, minimum samples and uncertainty; may return no entries")));
    }
    @GetMapping("/benchmarks") public PageResult<BenchmarkService.Card> list(
        @RequestParam(required = false) String category, @RequestParam(required = false) String kind, @RequestParam(required = false) String tag, @RequestParam(defaultValue = "") String q,
        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
        @RequestParam(defaultValue = "LATEST") String sort) { return service.catalog(category, kind, q, tag, page, size,sort); }
    @PostMapping("/benchmarks") @ResponseStatus(HttpStatus.CREATED)
    @org.springframework.transaction.annotation.Transactional
    public BenchmarkService.VersionView create(@AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.CreateInput input, @RequestHeader(value="Idempotency-Key",required=false) String key) {
        limits.check("create-benchmark:" + actor.id(), 20);
        String previous=receipts.reserve(actor,"benchmark",key,input);
        if(previous!=null) return service.detail(previous,actor);
        var result=service.create(actor,input);receipts.complete(actor,"benchmark",key,result.id());return result;
    }
    @PostMapping("/benchmarks/{slug}/versions") @ResponseStatus(HttpStatus.CREATED)
    @org.springframework.transaction.annotation.Transactional
    public BenchmarkService.VersionView add(@AuthenticationPrincipal Actor actor, @PathVariable String slug, @Valid @RequestBody BenchmarkService.VersionInput input, @RequestHeader(value="Idempotency-Key",required=false) String key) {
        limits.check("create-version:" + actor.id(), 30);
        String operation="version:"+slug,previous=receipts.reserve(actor,operation,key,input);
        if(previous!=null) return service.detail(previous,actor);
        var result=service.add(actor,slug,input);receipts.complete(actor,operation,key,result.id());return result;
    }
    @GetMapping("/benchmarks/{slug}/versions") public List<BenchmarkService.VersionView> history(@PathVariable String slug, @AuthenticationPrincipal Actor actor) { return service.history(slug, actor); }
    @GetMapping("/versions/{id}") public BenchmarkService.VersionView detail(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.detail(id, actor); }
    @PutMapping("/versions/{id}") public BenchmarkService.VersionView update(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.UpdateInput input) { return service.update(actor, id, input); }
    @PutMapping("/versions/{id}/numeric-key") public BenchmarkService.VersionView key(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody BenchmarkService.NumericKey input) { return service.setNumericKey(actor, id, input); }
    @GetMapping("/versions/{id}/numeric-key") public BenchmarkService.NumericKey privateKey(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.privateNumericKey(actor, id); }
    @PostMapping("/versions/{id}/request-review") public BenchmarkService.VersionView requestReview(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.requestReview(actor, id); }
    @GetMapping("/me/versions") public PageResult<BenchmarkService.VersionView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return service.mine(actor,page,size); }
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
