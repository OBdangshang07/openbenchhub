package io.openbenchhub.submission;

import io.openbenchhub.auth.*;
import io.openbenchhub.benchmark.BenchmarkService;
import io.openbenchhub.common.PageResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class SubmissionController {
    private final SubmissionService service; private final RequestLimits limits;
    private final io.openbenchhub.review.ComparisonExposureService exposures;
    public SubmissionController(SubmissionService service, RequestLimits limits, io.openbenchhub.review.ComparisonExposureService exposures) { this.service = service; this.limits = limits; this.exposures=exposures; }
    @PostMapping("/versions/{versionId}/submissions") @ResponseStatus(HttpStatus.CREATED)
    public SubmissionService.View create(@AuthenticationPrincipal Actor actor, @PathVariable String versionId,
        @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody SubmissionService.CreateInput input) {
        limits.check("submission:" + actor.id(), 60); return service.create(actor, versionId, key, input);
    }
    @PostMapping("/submissions/{id}/seal") public SubmissionService.View seal(@AuthenticationPrincipal Actor actor, @PathVariable String id) { return service.seal(actor, id); }
    @PutMapping("/submissions/{id}") public SubmissionService.View update(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody SubmissionService.UpdateInput input) { return service.update(actor,id,input); }
    @DeleteMapping("/submissions/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@AuthenticationPrincipal Actor actor,@PathVariable String id) { service.delete(actor,id); }
    @PostMapping("/submissions/{id}/hide") public SubmissionService.View hideOwn(@AuthenticationPrincipal Actor actor,@PathVariable String id) { return service.hideOwn(actor,id); }
    @PostMapping("/submissions/{id}/restore") public SubmissionService.View restoreOwn(@AuthenticationPrincipal Actor actor,@PathVariable String id) { return service.restoreOwn(actor,id); }
    @PostMapping("/submissions/{id}/preview-session") public SubmissionService.PreviewSession preview(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody SubmissionService.PreviewInput input) { limits.check("draft-preview:"+actor.id(),120);return service.previewSession(actor,id,input); }
    @GetMapping("/submissions/{id}") public SubmissionService.View detail(@AuthenticationPrincipal Actor actor, @PathVariable String id) {
        var submission=service.readable(id,actor); exposures.detailViewed(actor,submission); return service.detail(id,actor);
    }
    @GetMapping("/versions/{versionId}/submissions") public PageResult<SubmissionService.View> list(@PathVariable String versionId,
        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) { return service.list(versionId, page, size); }
    @GetMapping("/me/submissions") public PageResult<SubmissionService.View> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="false") boolean pendingMetadata) { return service.mine(actor,page,size,pendingMetadata); }
    @PostMapping("/admin/submissions/{id}/hide") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@AuthenticationPrincipal Actor actor, @PathVariable String id, @Valid @RequestBody BenchmarkService.Note input) { service.hide(actor, id, input.note()); }
    @PostMapping("/admin/submissions/{id}/restore") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@AuthenticationPrincipal Actor actor, @PathVariable String id, @Valid @RequestBody BenchmarkService.Note input) { service.restore(actor, id, input.note()); }
}
