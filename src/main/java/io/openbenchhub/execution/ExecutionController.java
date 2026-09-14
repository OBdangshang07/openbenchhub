package io.openbenchhub.execution;
import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.PageResult;
import io.openbenchhub.storage.LocalStorage;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController
public class ExecutionController {
    private final ExecutionService service; private final LocalStorage storage;
    public ExecutionController(ExecutionService service,LocalStorage storage) { this.service=service;this.storage=storage; }
    @PostMapping("/api/v1/admin/workers") public ExecutionService.WorkerCredential register(@AuthenticationPrincipal Actor actor,@Valid @RequestBody ExecutionService.WorkerInput input) { return service.register(actor,input); }
    @GetMapping("/api/v1/admin/workers") public List<ExecutionService.WorkerView> workers(@AuthenticationPrincipal Actor actor) {return service.workers(actor);}
    @DeleteMapping("/api/v1/admin/workers/{id}") public void revoke(@AuthenticationPrincipal Actor actor,@PathVariable String id) {service.revoke(actor,id);}
    @GetMapping("/api/v1/jobs/{id}") public ExecutionService.JobView job(@AuthenticationPrincipal Actor actor,@PathVariable String id) {return service.detail(actor,id);}
    @GetMapping("/api/v1/me/jobs") public PageResult<ExecutionService.JobView> jobs(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.mine(actor,page,size);}
    @PostMapping("/api/v1/jobs/{id}/cancel") public void cancel(@AuthenticationPrincipal Actor actor,@PathVariable String id) {service.cancel(actor,id);}
    @io.swagger.v3.oas.annotations.Hidden @PostMapping("/internal/worker/claim") public ExecutionService.Claim claim(@RequestHeader("X-Worker-Key") String key) {return service.claim(key);}
    @io.swagger.v3.oas.annotations.Hidden @PostMapping("/internal/worker/jobs/{id}/heartbeat") public Instant heartbeat(@RequestHeader("X-Worker-Key") String key,@RequestHeader("X-Lease-Token") String lease,@PathVariable String id) {return service.heartbeat(key,id,lease);}
    @io.swagger.v3.oas.annotations.Hidden @PostMapping("/internal/worker/jobs/{id}/complete") public ExecutionService.JobView complete(@RequestHeader("X-Worker-Key") String key,@RequestHeader("X-Lease-Token") String lease,@PathVariable String id,@Valid @RequestBody ExecutionService.Completion input) {return service.complete(key,id,lease,input);}
    @io.swagger.v3.oas.annotations.Hidden @GetMapping("/internal/worker/jobs/{id}/asset") public ResponseEntity<Resource> asset(@RequestHeader("X-Worker-Key") String key,@RequestHeader("X-Lease-Token") String lease,@PathVariable String id) {return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).body(new FileSystemResource(storage.blob(service.asset(key,id,lease))));}
}
