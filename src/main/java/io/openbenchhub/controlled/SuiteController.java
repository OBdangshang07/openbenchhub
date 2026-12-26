package io.openbenchhub.controlled;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.PageResult;
import io.openbenchhub.common.WriteReceipts;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class SuiteController {
    private final SuiteService suites;private final ControlledService runs;private final RequestLimits limits;private final WriteReceipts receipts;
    public SuiteController(SuiteService suites,ControlledService runs,RequestLimits limits,WriteReceipts receipts){this.suites=suites;this.runs=runs;this.limits=limits;this.receipts=receipts;}
    @GetMapping("/models") public List<SuiteService.ModelView> models(){return suites.models();}
    @PostMapping("/admin/models") public SuiteService.ModelView model(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.ModelInput input){return suites.model(actor,input);}
    @GetMapping("/harnesses") public List<SuiteService.HarnessView> harnesses(){return suites.harnesses();}
    @PostMapping("/admin/harnesses") public SuiteService.HarnessView harness(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.HarnessInput input){return suites.harness(actor,input);}
    @GetMapping("/suites") public PageResult<SuiteService.SuiteView> suites(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return suites.list(page,size);}
    @GetMapping("/suites/{id}") public SuiteService.SuiteView suite(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.detail(id,actor);}
    @PostMapping("/suites")
    @org.springframework.transaction.annotation.Transactional
    public SuiteService.SuiteView userCreate(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.SuiteInput input,@RequestHeader(value="Idempotency-Key",required=false) String key){
        actor.requireScope(AgentPermissions.SUITE);
        limits.check("suite-create:"+actor.id(),30);
        String previous=receipts.reserve(actor,"suite",key,input);
        if(previous!=null)return suites.detail(previous,actor);
        var result=suites.create(actor,input);receipts.complete(actor,"suite",key,result.id());return result;
    }
    @PutMapping("/suites/{id}") public SuiteService.SuiteView update(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody SuiteService.SuiteUpdate input){return suites.update(actor,id,input);}
    @PostMapping("/suites/{id}/request-review") public SuiteService.SuiteView requestReview(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.requestReview(actor,id);}
    @GetMapping("/suites/{id}/versions") public List<SuiteService.SuiteView> history(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.history(id,actor);}
    @GetMapping("/me/suites") public PageResult<SuiteService.SuiteView> mySuites(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return suites.mine(actor,page,size);}
    @GetMapping("/admin/suites") public PageResult<SuiteService.SuiteView> reviewQueue(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="IN_REVIEW") String status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return suites.reviewQueue(actor,status,page,size);}
    @PostMapping("/admin/suites/{id}/review") public SuiteService.SuiteView review(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody SuiteService.SuiteReview input){return suites.review(actor,id,input);}
    @PostMapping("/admin/suites/{id}/withdraw") public void withdraw(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody io.openbenchhub.benchmark.BenchmarkService.Note input){suites.withdraw(actor,id,input);}
    @PostMapping("/admin/suites") public SuiteService.SuiteView create(@AuthenticationPrincipal Actor actor,@Valid @RequestBody SuiteService.SuiteInput input){return suites.create(actor,input);}
    @PostMapping("/admin/suites/{id}/publish") public SuiteService.SuiteView publish(@AuthenticationPrincipal Actor actor,@PathVariable String id){return suites.publish(actor,id);}
    @GetMapping("/suites/{id}/leaderboard") public SuiteService.Leaderboard leaderboard(@PathVariable String id){return suites.leaderboard(id);}
    @PostMapping("/admin/controlled-runs") public ControlledService.RunView run(@AuthenticationPrincipal Actor actor,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody ControlledService.RunInput input){limits.check("controlled:"+actor.id(),10);return runs.create(actor,key,input);}
    @GetMapping("/controlled-runs/{id}") public ControlledService.RunView run(@AuthenticationPrincipal Actor actor,@PathVariable String id){return runs.detail(actor,id);}
    @GetMapping("/me/controlled-runs") public PageResult<ControlledService.RunView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return runs.mine(actor,page,size);}
    @PostMapping("/controlled-runs/{id}/cancel") public void cancel(@AuthenticationPrincipal Actor actor,@PathVariable String id){runs.cancel(actor,id);}
}
