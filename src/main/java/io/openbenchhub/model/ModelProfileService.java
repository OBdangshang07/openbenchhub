package io.openbenchhub.model;

import io.openbenchhub.common.*;
import io.openbenchhub.benchmark.BenchmarkSpec;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.ranking.RankingService;
import io.openbenchhub.ranking.RankingService.*;
import io.openbenchhub.submission.RunConfig;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static io.openbenchhub.common.Db.*;

@Service @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class ModelProfileService {
    private final Db db;private final Json json;private final ModelIdentityService models;private final RankingService ranks;private final SuiteService suites;
    private final io.openbenchhub.ranking.RankingReadCache cache;
    public ModelProfileService(Db db,Json json,ModelIdentityService models,RankingService ranks,SuiteService suites,io.openbenchhub.ranking.RankingReadCache cache){this.db=db;this.json=json;this.models=models;this.ranks=ranks;this.suites=suites;this.cache=cache;}
    public record Profile(ModelIdentityService.ModelIdentityView model,List<ModelIdentityService.Alias> aliases,List<Identity> configurations,
        @Schema(nullable=true) String selectedConfiguration,Board board,@Schema(nullable=true) Snapshot snapshot) {}
    public record ModelVersionResult(Member member,List<Row> entries,long artifactCount,@Schema(nullable=true) String firstArtifactId) {}
    public record ModelArtifact(String id,String versionId,String modelIdentityId,String declaredModel,@Schema(nullable=true) String provider,@Schema(nullable=true) String harness,@Schema(nullable=true) String harnessVersion,Instant createdAt,
        String benchmarkTitle,String benchmarkSlug,String benchmarkVersion,String category,String uploaderDisplayName,Instant sealedAt,@Schema(nullable=true) String reasoningEffort) {}
    private record Source(String from,List<Object> args) {}
    private String slots(int n){return String.join(",",Collections.nCopies(n,"?"));}
    private Source source(String id,Track track){
        var ids=models.family(id);String from;
        if(track==Track.COMMUNITY)from=" from submission_model_assignments a join effective_submissions s on s.id=a.submission_id join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where s.status='SEALED' and s.provenance='SELF_REPORTED' and s.model_rank_eligible=true and a.model_identity_id in ("+slots(ids.size())+")";
        else from=" from controlled_run_items i join controlled_runs r on r.id=i.run_id join model_catalog m on m.id=r.model_id join harness_catalog h on h.id=r.harness_id join benchmark_versions v on v.id=i.version_id join benchmarks b on b.id=v.benchmark_id left join effective_submissions s on s.id=i.submission_id where i.started_at is not null and (s.id is null or (s.status='SEALED' and s.provenance='PLATFORM_CONTROLLED' and s.leaderboard_eligibility='SUITE_CANDIDATE')) and m.model_identity_id in ("+slots(ids.size())+")";
        return new Source(from+" and v.status='PUBLISHED' and b.active=true",new ArrayList<>(ids));
    }
    public List<Identity> configurations(String id,Track track){var source=source(id,track);var model=models.canonical(id);var result=new TreeMap<String,Identity>();
        if(track==Track.COMMUNITY){
            // Project only the comparison conditions; large text answers and sealed payloads never enter this query.
            String columns="select distinct JSON_OBJECT('model',s.run_config_json->'$.model','provider',s.run_config_json->'$.provider','harness',s.run_config_json->'$.harness','harnessVersion',s.run_config_json->'$.harnessVersion','attempts',s.run_config_json->'$.attempts','networkUsed',s.run_config_json->'$.networkUsed','reasoningEffort',s.run_config_json->'$.reasoningEffort') config";
            for(var row:db.jdbc.queryForList(columns+source.from,source.args.toArray())){var identity=ranks.identity(json.read(str(row,"config"),RunConfig.class),model);result.put(identity.key(),identity);}
        }else for(var row:db.jdbc.queryForList("select distinct r.model_id,r.harness_id,m.provider,m.display_name,m.revision model_revision,h.name harness_name,h.revision harness_revision"+source.from,source.args.toArray())){var identity=ranks.platform(row,model);result.put(identity.key(),identity);}
        return List.copyOf(result.values());
    }
    public Profile profile(String id,Track track,String configuration,String scope,String contextId){
        return cache.get("model-profile",Profile.class,()->computeProfile(id,track,configuration,scope,contextId),id,track,configuration,scope,contextId);
    }
    private Profile computeProfile(String id,Track track,String configuration,String scope,String contextId){
        var model=models.canonical(id);Board board;Snapshot snapshot=null;
        switch(scope){case "GLOBAL"->{var global=ranks.global(track,contextId);board=global.board();snapshot=global.snapshot();}case "SUITE"->{if(contextId==null)throw ApiException.bad("A fixed suite ID is required");board=ranks.suite(contextId,track);}case "VERSION"->{if(contextId==null)throw ApiException.bad("A fixed benchmark version ID is required");board=ranks.version(contextId,track);}default->throw ApiException.bad("Invalid profile scope");}
        var configs=new TreeMap<String,Identity>();configurations(id,track).forEach(c->configs.put(c.key(),c));for(var row:board.entries())if(matches(row.identity(),model.id()))configs.put(row.identity().key(),row.identity());
        String selected=configuration==null||configuration.isBlank()?(configs.size()==1?configs.firstKey():null):configuration;
        if(selected!=null&&!configs.containsKey(selected))throw ApiException.bad("This configuration is not available for the selected model and source");
        var entries=board.entries().stream().filter(r->matches(r.identity(),model.id())&&r.identity().key().equals(selected)).toList();
        var subset=new Board(board.scope(),board.id(),board.track(),board.policy(),board.minimumSamples(),board.sampleUnit(),board.members(),entries,board.valid(),board.explanation());
        return new Profile(model,models.aliases(id),List.copyOf(configs.values()),selected,subset,snapshot);
    }
    private boolean matches(Identity identity,String id){return id.equals(identity.modelIdentityId());}
    private Source filtered(String id,Track track,String configuration,String category,String versionId,String suiteId){
        var src=source(id,track);String from=src.from;var args=src.args;
        if(category!=null&&!category.isBlank()){try{BenchmarkSpec.Category.valueOf(category);}catch(IllegalArgumentException e){throw ApiException.bad("Invalid category");}from+=" and v.category=?";args.add(category);}
        if(versionId!=null){from+=" and v.id=?";args.add(versionId);}
        if(suiteId!=null){var ids=suites.detail(suiteId,null).definition().members().stream().map(SuiteService.Member::versionId).toList();from+=" and v.id in ("+slots(ids.size())+")";args.addAll(ids);}
        if(configuration!=null&&!configuration.isBlank()){
            var configs=configurations(id,track);var selected=configs.stream().filter(c->c.key().equals(configuration)).findFirst().orElse(null);
            if(selected==null){from+=" and 1=0";}else if(track==Track.PLATFORM){String[] pair=selected.key().split(":",2);from+=" and r.model_id=? and r.harness_id=?";args.add(pair[0]);args.add(pair[1]);}
            else {
                for(String field:List.of("provider","harness","harnessVersion"))
                    from+=" and (case when json_type(s.run_config_json->'$."+field+"')='STRING' then lower(trim(regexp_replace(s.run_config_json->>'$."+field+"','[[:space:]]+',' '))) else '' end)=?";
                from+=" and cast(nullif(s.run_config_json->>'$.attempts','null') as unsigned) <=> ? and nullif(s.run_config_json->>'$.networkUsed','null') <=> ?";
                args.addAll(Arrays.asList(selected.provider(),selected.harness(),selected.harnessVersion(),selected.attempts(),selected.networkUsed()==null?null:selected.networkUsed().toString()));
                from+=" and (case when json_type(s.run_config_json->'$.reasoningEffort')='STRING' then lower(trim(regexp_replace(s.run_config_json->>'$.reasoningEffort','[[:space:]]+',' '))) else '' end)=?";
                args.add(selected.reasoningEffort()==null?"":selected.reasoningEffort().strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT));
            }
        }return new Source(from,args);
    }
    public PageResult<ModelVersionResult> results(String id,Track track,String config,String category,String versionId,String suiteId,int page,int size){
        int start=offset(page,size);String model=models.canonical(id).id();var source=filtered(id,track,config,category,versionId,suiteId);long count=db.jdbc.queryForObject("select count(distinct v.id)"+source.from,Long.class,source.args.toArray());var args=new ArrayList<>(source.args);args.add(size);args.add(start);
        var ids=db.jdbc.queryForList("select distinct v.id,v.published_at"+source.from+" order by v.published_at desc,v.id limit ? offset ?",args.toArray()).stream().map(r->str(r,"id")).toList();var board=ranks.versions(ids,track);var results=new ArrayList<ModelVersionResult>();
        var artifactCounts=new HashMap<String,Map<String,Object>>();
        if(!ids.isEmpty()) {
            var artifactArgs=new ArrayList<>(source.args);artifactArgs.addAll(ids);
            for(var r:db.jdbc.queryForList("select v.id,count(distinct s.id) artifact_count,min(s.id) first_artifact"+source.from+" and s.id is not null and v.id in ("+slots(ids.size())+") group by v.id",artifactArgs.toArray()))artifactCounts.put(str(r,"id"),r);
        }
        for(int n=0;n<board.members().size();n++){final int index=n;var member=board.members().get(n);var eligible=board.entries().stream().map(r->r.parts().get(index)).filter(p->p.status().equals("RANKED")).map(Part::score).sorted(Comparator.reverseOrder()).toList();var entries=new ArrayList<Row>();
            for(var row:board.entries()){var part=row.parts().get(n);if(!matches(row.identity(),model)||part.status().equals("MISSING")||(config!=null&&!config.isBlank()&&!config.equals(row.identity().key())))continue;
                boolean ranked=part.status().equals("RANKED");Integer rank=ranked?1+(int)eligible.stream().filter(s->s>part.score()+1e-9).count():null;var domains=new ArrayList<Domain>();for(var c:BenchmarkSpec.Category.values())domains.add(new Domain(c.name(),ranked&&member.category().equals(c.name())?part.score():null,ranked&&member.category().equals(c.name())?1:0,member.category().equals(c.name())?1:0));entries.add(new Row(row.identity(),rank,ranked?part.score():null,ranked?1:0,ranked?"RANKED":"CANDIDATE",List.of(part),domains));}
            entries.sort(Comparator.comparing(Row::score,Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(r->r.identity().key()));
            var artifacts=artifactCounts.get(member.versionId());
            results.add(new ModelVersionResult(member,entries,artifacts==null?0:((Number)artifacts.get("artifact_count")).longValue(),artifacts==null?null:str(artifacts,"first_artifact")));
        }return new PageResult<>(results,page,size,count,(int)((count+size-1)/size));
    }
    public PageResult<ModelArtifact> artifacts(String id,Track track,String configuration,String versionId,int page,int size) {
        return artifacts(id,track,configuration,versionId,null,page,size);
    }
    public PageResult<ModelArtifact> artifacts(String id,Track track,String configuration,String versionId,String category,int page,int size) {
        int start=offset(page,size);String model=models.canonical(id).id();var src=filtered(id,track,configuration,category,versionId,null);
        String from=src.from+" and s.id is not null";
        long count=db.jdbc.queryForObject("select count(distinct s.id)"+from,Long.class,src.args.toArray());
        var args=new ArrayList<>(src.args);args.add(size);args.add(start);
        var items=db.jdbc.queryForList("select distinct s.id,s.version_id,s.run_config_json,s.created_at,s.sealed_at,v.title,v.number,v.category,b.slug,(select coalesce(nullif(u.display_name,''),'用户') from user_accounts u where u.id=s.owner_id) uploader"+from+" order by s.sealed_at desc,s.id limit ? offset ?",args.toArray()).stream().map(r->{
            var run=json.read(str(r,"run_config_json"),RunConfig.class);
            return new ModelArtifact(str(r,"id"),str(r,"version_id"),model,run.model(),run.provider(),run.harness(),run.harnessVersion(),instant(r,"created_at"),
                str(r,"title"),str(r,"slug"),str(r,"number"),str(r,"category"),str(r,"uploader"),instant(r,"sealed_at"),run.reasoningEffort());
        }).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
}
