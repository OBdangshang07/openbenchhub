package io.openbenchhub.review;

import io.openbenchhub.auth.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class ReviewController {
    private final ReviewService service; private final RequestLimits limits;
    public ReviewController(ReviewService service, RequestLimits limits) { this.service = service; this.limits = limits; }
    @PostMapping("/comparisons/quick-start") public org.springframework.http.ResponseEntity<ReviewService.QuickView> quickStart(
        @AuthenticationPrincipal Actor actor,@Valid @RequestBody ReviewService.QuickInput input) {
        limits.check("pair:"+actor.id(),100); return noStore(service.quickStart(actor,input));
    }
    @PostMapping("/versions/{id}/pairs") public ReviewService.PairView issue(@AuthenticationPrincipal Actor actor, @PathVariable String id,
        @RequestParam(defaultValue="ANONYMOUS") ReviewService.ComparisonMode mode) {
        limits.check("pair:" + actor.id(), 100); return service.issue(actor, id, mode);
    }
    @GetMapping("/pairs/{id}") public ReviewService.PairView pair(@AuthenticationPrincipal Actor actor, @PathVariable String id) { return service.detail(actor, id); }
    @PostMapping("/pairs/{id}/vote") public ReviewService.VoteView vote(@AuthenticationPrincipal Actor actor, @PathVariable String id, @Valid @RequestBody ReviewService.VoteInput input) { return service.vote(actor, id, input.choice()); }
    @GetMapping("/versions/{id}/statistics") public ReviewService.Statistics statistics(@PathVariable String id) { return service.statistics(id); }
    @GetMapping("/versions/{id}/comparison-status") public org.springframework.http.ResponseEntity<ReviewService.ComparisonStatus> comparisonStatus(@AuthenticationPrincipal Actor actor, @PathVariable String id,
        @RequestParam(defaultValue="ANONYMOUS") ReviewService.ComparisonMode mode) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(service.comparisonStatus(actor, id, mode));
    }
    @PostMapping("/versions/{id}/comparison-rounds") public org.springframework.http.ResponseEntity<ReviewService.RoundView> start(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ReviewService.RoundInput input) {
        limits.check("pair:"+actor.id(),100); return noStore(service.startRound(actor,id,input.mode()));
    }
    @GetMapping("/comparison-rounds/{id}") public org.springframework.http.ResponseEntity<ReviewService.RoundView> round(@AuthenticationPrincipal Actor actor,@PathVariable String id) { return noStore(service.round(actor,id)); }
    @PostMapping("/comparison-rounds/{id}/next") public org.springframework.http.ResponseEntity<ReviewService.RoundView> next(@AuthenticationPrincipal Actor actor,@PathVariable String id) {
        limits.check("pair:"+actor.id(),100);return noStore(service.nextRound(actor,id));
    }
    @PostMapping("/comparison-rounds/{id}/reveal") public org.springframework.http.ResponseEntity<ReviewService.RoundView> reveal(@AuthenticationPrincipal Actor actor,@PathVariable String id) {return noStore(service.revealRound(actor,id));}
    private <T> org.springframework.http.ResponseEntity<T> noStore(T body) {return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(body);}
    @GetMapping("/submissions/{id}/evaluations") public List<ReviewService.EvaluationView> evaluations(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.evaluations(id, actor); }
    @PostMapping("/admin/submissions/{id}/rubric-reviews") public ReviewService.EvaluationView rubric(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody ReviewService.RubricInput input) { return service.rubric(actor, id, input); }
    @PostMapping("/submissions/{id}/reviews") public ReviewService.EvaluationView assignedReview(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ReviewService.RubricInput input) {return service.rubric(actor,id,input);}
    @PostMapping("/evaluations/{id}/corrections") public ReviewService.EvaluationView correct(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ReviewService.RubricInput input) {return service.correction(actor,id,input);}
}
