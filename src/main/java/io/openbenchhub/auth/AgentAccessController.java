package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class AgentAccessController {
    private final AgentAccessService service; private final RequestLimits limits;
    public AgentAccessController(AgentAccessService service, RequestLimits limits) { this.service=service; this.limits=limits; }
    public record PollInput(@NotBlank @Size(max=128) String deviceCode) {}
    @PostMapping("/agent/device") @ResponseStatus(HttpStatus.CREATED)
    public AgentAccessService.StartResult start(@Valid @RequestBody AgentAccessService.StartInput input,HttpServletRequest request) {
        limits.check("agent-device:"+request.getRemoteAddr(),30);return service.start(input);
    }
    @PostMapping("/agent/device/token")
    public AgentAccessService.PollResult poll(@Valid @RequestBody PollInput input,HttpServletRequest request) {
        limits.check("agent-poll-ip:"+request.getRemoteAddr(),900);
        limits.check("agent-poll:"+Json.hash(input.deviceCode()),240);return service.poll(input.deviceCode());
    }
    @GetMapping("/agent/device")
    public AgentAccessService.DeviceView inspect(@AuthenticationPrincipal Actor actor,@RequestParam @Size(max=16) String code) {
        limits.check("agent-inspect:"+actor.id(),60);return service.inspect(code);
    }
    @PostMapping("/agent/device/decision")
    public AgentAccessService.DeviceView decide(@AuthenticationPrincipal Actor actor,@Valid @RequestBody AgentAccessService.DecideInput input) {
        limits.check("agent-decide:"+actor.id(),30);return service.decide(actor,input);
    }
    @GetMapping("/me/agent-grants") public List<AgentAccessService.GrantView> mine(@AuthenticationPrincipal Actor actor) {return service.list(actor);}
    @GetMapping("/me/agent-grants/page")
    public PageResult<AgentAccessService.GrantView> page(@AuthenticationPrincipal Actor actor,
            @RequestParam(defaultValue="ALL") AgentAccessService.GrantStatus status,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.page(actor,status,page,size);
    }
    @DeleteMapping("/me/agent-grants") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeAll(@AuthenticationPrincipal Actor actor) {
        limits.check("agent-revoke-all:"+actor.id(),10);
        service.revokeOwnedGrants(actor);
    }
    @DeleteMapping("/me/agent-grants/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal Actor actor,@PathVariable String id) {service.revoke(actor,id);}
    @GetMapping("/agent/session") public AgentAccessService.GrantView session(@AuthenticationPrincipal Actor actor) {return service.session(actor);}
}
