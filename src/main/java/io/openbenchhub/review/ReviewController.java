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
    @PostMapping("/versions/{id}/pairs") public ReviewService.PairView issue(@AuthenticationPrincipal Actor actor, @PathVariable String id) {
        limits.check("pair:" + actor.id(), 100); return service.issue(actor, id);
    }
    @GetMapping("/pairs/{id}") public ReviewService.PairView pair(@AuthenticationPrincipal Actor actor, @PathVariable String id) { return service.detail(actor, id); }
    @PostMapping("/pairs/{id}/vote") public ReviewService.VoteView vote(@AuthenticationPrincipal Actor actor, @PathVariable String id, @Valid @RequestBody ReviewService.VoteInput input) { return service.vote(actor, id, input.choice()); }
    @GetMapping("/versions/{id}/statistics") public ReviewService.Statistics statistics(@PathVariable String id) { return service.statistics(id); }
    @GetMapping("/submissions/{id}/evaluations") public List<ReviewService.EvaluationView> evaluations(@PathVariable String id, @AuthenticationPrincipal Actor actor) { return service.evaluations(id, actor); }
    @PostMapping("/admin/submissions/{id}/rubric-reviews") public ReviewService.EvaluationView rubric(@PathVariable String id, @AuthenticationPrincipal Actor actor, @Valid @RequestBody ReviewService.RubricInput input) { return service.rubric(actor, id, input); }
    @PostMapping("/submissions/{id}/reviews") public ReviewService.EvaluationView assignedReview(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ReviewService.RubricInput input) {return service.rubric(actor,id,input);}
    @PostMapping("/evaluations/{id}/corrections") public ReviewService.EvaluationView correct(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ReviewService.RubricInput input) {return service.correction(actor,id,input);}
}
