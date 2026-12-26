package io.openbenchhub.ranking;

import io.openbenchhub.auth.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.ranking.RankingService.Track;
import static io.openbenchhub.ranking.PreferenceRankingService.Source;
import static io.openbenchhub.ranking.LiveRankingService.*;

@RestController @RequestMapping("/api/v1")
public class LiveRankingController {
    private final LiveRankingService live;private final RequestLimits limits;
    public LiveRankingController(LiveRankingService live,RequestLimits limits){this.live=live;this.limits=limits;}
    @GetMapping("/rankings/live") public ResponseEntity<LiveBoard> board(@RequestParam(defaultValue="GLOBAL") Scope scope,@RequestParam(required=false) String scopeId,
            @RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(defaultValue="PREFERENCE") Metric metric,@RequestParam(defaultValue="ALL") Source source){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(live.board(scope,scopeId,track,metric,source));}
    @GetMapping("/model-identities/{id}/live-ranking") public ResponseEntity<LiveBoard> model(@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(defaultValue="PREFERENCE") Metric metric,@RequestParam(defaultValue="ALL") Source source){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(live.model(id,track,metric,source));}
    @GetMapping("/admin/rankings/live/pool") public List<PoolState> pool(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(defaultValue="PREFERENCE") Metric metric,@RequestParam(defaultValue="ALL") Source source){return live.pool(actor,track,metric,source);}
    @PutMapping("/admin/rankings/live/exclusions/{benchmarkId}") public void exclude(@AuthenticationPrincipal Actor actor,@PathVariable String benchmarkId,@Valid @RequestBody ExclusionInput input){limits.check("live-ranking-moderate:"+actor.id(),60);live.exclude(actor,benchmarkId,input);}
}
