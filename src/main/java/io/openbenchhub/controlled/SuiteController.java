package io.openbenchhub.controlled;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.PageResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class SuiteController {
    private final SuiteService suites;private final ControlledService runs;private final RequestLimits limits;
    public SuiteController(SuiteService suites,ControlledService runs,RequestLimits limits){this.suites=suites;this.runs=runs;this.limits=limits;}
    @GetMapping("/models") public List<SuiteService.ModelView> models(){return suites.models();}
    @PostMapping("/admin/models") public SuiteService.ModelView model(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.ModelInput input){return suites.model(actor,input);}
    @GetMapping("/harnesses") public List<SuiteService.HarnessView> harnesses(){return suites.harnesses();}
    @PostMapping("/admin/harnesses") public SuiteService.HarnessView harness(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.HarnessInput input){return suites.harness(actor,input);}
    @GetMapping("/suites") public PageResult<SuiteService.SuiteView> suites(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return suites.list(page,size);}
    @GetMapping("/suites/{id}") public SuiteService.SuiteView suite(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.detail(id,actor);}
    @PostMapping("/admin/suites") public SuiteService.SuiteView create(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.SuiteInput input){return suites.create(actor,input);}
    @PostMapping("/admin/suites/{id}/publish") public SuiteService.SuiteView publish(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.publish(actor,id);}
    @GetMapping("/suites/{id}/leaderboard") public SuiteService.Leaderboard leaderboard(@PathVariable String id){return suites.leaderboard(id);}
    @PostMapping("/admin/controlled-runs") public ControlledService.RunView run(@AuthenticationPrincipal Actor actor,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody ControlledService.RunInput input){limits.check("controlled:"+actor.id(),10);return runs.create(actor,key,input);}
    @GetMapping("/controlled-runs/{id}") public ControlledService.RunView run(@AuthenticationPrincipal Actor actor,@PathVariable String id){return runs.detail(actor,id);}
    @GetMapping("/me/controlled-runs") public PageResult<ControlledService.RunView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return runs.mine(actor,page,size);}
    @PostMapping("/controlled-runs/{id}/cancel") public void cancel(@AuthenticationPrincipal Actor actor,@PathVariable String id){runs.cancel(actor,id);}
}
