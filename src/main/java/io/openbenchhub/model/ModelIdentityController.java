package io.openbenchhub.model;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.BenchmarkService;
import io.openbenchhub.common.PageResult;
import io.openbenchhub.ranking.RankingService.Track;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.model.ModelIdentityService.*;

@RestController @RequestMapping("/api/v1")
public class ModelIdentityController {
    private final ModelIdentityService models;private final ModelProfileService profiles;
    public ModelIdentityController(ModelIdentityService models,ModelProfileService profiles){this.models=models;this.profiles=profiles;}
    @GetMapping("/model-identities") public PageResult<ModelIdentityView> list(@AuthenticationPrincipal Actor actor,@RequestParam(required=false) String q,@RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return models.list(q,status,page,size,actor);}
    @GetMapping("/model-identities/resolve") public Resolution resolve(@RequestParam @Size(max=160) String name,@RequestParam(defaultValue="") @Size(max=100) String provider,@RequestParam(required=false) @Size(max=36) String modelIdentityId){return models.resolve(name,provider,modelIdentityId);}
    @GetMapping("/model-identities/{id}") public ModelIdentityView detail(@AuthenticationPrincipal Actor actor,@PathVariable String id){return models.readable(id,actor);}
    @GetMapping("/model-identities/{id}/profile") public ModelProfileService.Profile profile(@AuthenticationPrincipal Actor actor,@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(required=false) String configuration,@RequestParam(defaultValue="GLOBAL") String scope,@RequestParam(required=false) String contextId){models.readable(id,actor);return profiles.profile(id,track,configuration,scope,contextId);}
    @GetMapping("/model-identities/{id}/results") public PageResult<ModelProfileService.ModelVersionResult> results(@AuthenticationPrincipal Actor actor,@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(required=false) String configuration,@RequestParam(required=false) String category,@RequestParam(required=false) String versionId,@RequestParam(required=false) String suiteId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){models.readable(id,actor);return profiles.results(id,track,configuration,category,versionId,suiteId,page,size);}
    @GetMapping("/model-identities/{id}/artifacts") public PageResult<ModelProfileService.ModelArtifact> artifacts(@AuthenticationPrincipal Actor actor,@PathVariable String id,@RequestParam(defaultValue="COMMUNITY") Track track,@RequestParam(required=false) String configuration,@RequestParam(required=false) String versionId,@RequestParam(required=false) String category,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){models.readable(id,actor);return profiles.artifacts(id,track,configuration,versionId,category,page,size);}
    @PostMapping("/admin/model-identities") @ResponseStatus(HttpStatus.CREATED) public ModelIdentityView create(@AuthenticationPrincipal Actor actor,@Valid @RequestBody Input input){return models.create(actor,input);}
    @PutMapping("/admin/model-identities/{id}") public ModelIdentityView update(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody Input input){return models.update(actor,id,input);}
    @GetMapping("/admin/model-identities/{id}/aliases") public List<Alias> aliases(@AuthenticationPrincipal Actor actor,@PathVariable String id){actor.requireAdmin();return models.aliases(id);}
    @PostMapping("/admin/model-identities/{id}/aliases") public Alias alias(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody AliasInput input){return models.alias(actor,id,input);}
    @DeleteMapping("/admin/model-identities/{id}/aliases/{aliasId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void revoke(@AuthenticationPrincipal Actor actor,@PathVariable String id,@PathVariable String aliasId,@RequestParam @NotBlank @Size(max=2000) String note){models.revokeAlias(actor,id,aliasId,note);}
    @GetMapping("/admin/model-identities/{id}/merge-preview") public MergePreview preview(@AuthenticationPrincipal Actor actor,@PathVariable String id,@RequestParam String targetId){return models.mergePreview(actor,id,targetId);}
    @PostMapping("/admin/model-identities/{id}/merge") public ModelIdentityView merge(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody MergeInput input){return models.merge(actor,id,input);}
    @PostMapping("/admin/model-identities/{id}/undo-merge") public ModelIdentityView undo(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody BenchmarkService.Note input){return models.undoMerge(actor,id,input.note());}
    @PutMapping("/admin/submissions/{id}/model-identity") public ModelIdentityView correct(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody AssignmentInput input){return models.correct(actor,id,input);}
    @PutMapping("/admin/models/{id}/identity") public ModelIdentityView catalog(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody AssignmentInput input){return models.linkCatalog(actor,id,input);}
    @GetMapping("/admin/model-identities/backfill") public BackfillPreview backfill(@AuthenticationPrincipal Actor actor){return models.backfillPreview(actor);}
    @PostMapping("/admin/model-identities/backfill") public BackfillPreview backfill(@AuthenticationPrincipal Actor actor,@Valid @RequestBody BackfillInput input){return models.backfill(actor,input);}
}
