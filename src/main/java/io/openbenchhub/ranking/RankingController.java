package io.openbenchhub.ranking;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.PageResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import static io.openbenchhub.ranking.RankingService.*;

@RestController @RequestMapping("/api/v1")
public class RankingController {
    private final RankingService rankings; private final RequestLimits limits; private final PreferenceRankingService preferences; private final RankingDiagnosticsService diagnostics;
    public RankingController(RankingService rankings,RequestLimits limits,PreferenceRankingService preferences,RankingDiagnosticsService diagnostics){this.rankings=rankings;this.limits=limits;this.preferences=preferences;this.diagnostics=diagnostics;}
    @GetMapping("/rankings/versions/{id}/preferences") public PreferenceRankingService.PreferenceBoard preferences(@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(defaultValue="ALL") PreferenceRankingService.Source source){return preferences.version(id,track,source);}
    @GetMapping("/rankings/versions/{id}") public Board version(@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track){return rankings.version(id,track);}
    @GetMapping("/rankings/suites/{id}") public Board suite(@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track){return rankings.suite(id,track);}
    @GetMapping("/rankings/global") public Global global(@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(required=false) String snapshotId){return rankings.global(track,snapshotId);}
    @GetMapping("/rankings/global/diagnostics") public ResponseEntity<RankingDiagnosticsService.Diagnostics> diagnostics(@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(required=false) String snapshotId){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(diagnostics.global(track,snapshotId));}
    @GetMapping("/rankings/snapshots") public PageResult<Snapshot> snapshots(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return rankings.snapshots(page,size);}
    @GetMapping("/admin/rankings/pool") public List<PoolMember> pool(@AuthenticationPrincipal Actor actor){return rankings.pool(actor);}
    @PutMapping("/admin/rankings/pool/{versionId}") public void admit(@AuthenticationPrincipal Actor actor,@PathVariable String versionId,@Valid @RequestBody PoolInput input){rankings.admit(actor,versionId,input);}
    @DeleteMapping("/admin/rankings/pool/{versionId}") public void remove(@AuthenticationPrincipal Actor actor,@PathVariable String versionId){rankings.remove(actor,versionId);}
    @GetMapping("/admin/rankings/preview") public Preview preview(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="3") int minimumSamples){return rankings.preview(actor,minimumSamples);}
    @PostMapping("/admin/rankings/snapshots") public Snapshot publish(@AuthenticationPrincipal Actor actor,@Valid @RequestBody PublishInput input){limits.check("ranking-publish:"+actor.id(),20);return rankings.publish(actor,input);}
}
