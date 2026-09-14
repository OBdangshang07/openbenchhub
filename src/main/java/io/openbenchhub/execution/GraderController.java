package io.openbenchhub.execution;
import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.BenchmarkService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/versions/{id}")
public class GraderController {
    private final GraderService graders; private final BenchmarkService benchmarks;
    public GraderController(GraderService graders,BenchmarkService benchmarks) { this.graders=graders;this.benchmarks=benchmarks; }
    @PutMapping("/grader") public GraderService.PublicConfig configure(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody GraderService.Config input) { return graders.configure(actor,id,input); }
    @GetMapping("/grader") public GraderService.PublicConfig rule(@AuthenticationPrincipal Actor actor,@PathVariable String id) { benchmarks.detail(id,actor);return graders.publicConfig(id); }
    @GetMapping("/grader/private") public GraderService.Config key(@AuthenticationPrincipal Actor actor,@PathVariable String id) { return graders.privateConfig(actor,id); }
}
