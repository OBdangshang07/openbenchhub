package io.openbenchhub.model;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import io.openbenchhub.submission.RunConfig;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.text.Normalizer;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

/** Identity is a cataloguing fact. It never verifies an uploader's model claim. */
@Service
public class ModelIdentityService {
    private final Db db; private final Json json; private final Audit audit;
    public ModelIdentityService(Db db,Json json,Audit audit){this.db=db;this.json=json;this.audit=audit;}
    public record ModelIdentityView(String id,String displayName,String manufacturer,String revision,String variant,String description,
        @Schema(nullable=true) String sourceUrl,String status,@Schema(nullable=true) String canonicalId,String detailUrl) {}
    public record Resolution(String status,String normalizedKey,@Schema(nullable=true) ModelIdentityView model,List<ModelIdentityView> candidates) {}
    public record Alias(String id,String alias,String scope,String status) {}
    public record Input(@NotBlank @Size(max=160) String displayName,@NotBlank @Size(max=100) String manufacturer,
        @NotNull @Size(max=160) String revision,@NotNull @Size(max=160) String variant,@NotNull @Size(max=4000) String description,
        @Size(max=2000) String sourceUrl,@Pattern(regexp="PENDING|CONFIRMED") String status,@NotBlank @Size(max=2000) String note) {}
    public record AliasInput(@NotBlank @Size(max=160) String alias,@NotNull @Size(max=100) String scope,@NotBlank @Size(max=2000) String note) {}
    public record AssignmentInput(@NotBlank @Size(max=36) String modelIdentityId,@NotBlank @Size(max=2000) String note) {}
    public record MergeInput(@NotBlank @Size(max=36) String targetId,@Min(0) long revision,@NotBlank @Size(max=2000) String note) {}
    public record MergePreview(String sourceId,String targetId,long submissions,long catalogEntries,long snapshots,long revision) {}
    public record BackfillItem(String submissionId,String declaredModel,String provider,Resolution resolution) {}
    public record BackfillPreview(long remainingSubmissions,long remainingCatalog,List<BackfillItem> items) {}
    public record BackfillInput(@Min(1) @Max(100) int limit,@NotBlank @Size(max=2000) String note) {}
    public static String key(String value){
        if(value==null)return "";
        // Keep '.', '/', ':', '+', digits and variant suffixes; only known presentation separators disappear.
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\p{Z}\\s_\\-‐‑‒–—]","");
    }
    public static String namespace(String value){return value==null?"":Normalizer.normalize(value,Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);}
    private void validateName(String value){if(value==null||value.isBlank()||value.length()>160||key(value).isEmpty()||value.codePoints().anyMatch(Character::isISOControl))throw ApiException.bad("A model name of 1–160 characters is required");}
    public long revision(){return db.jdbc.queryForObject("select revision from model_identity_registry where id=1",Long.class);}
    private void lock(){db.one("select id from model_identity_registry where id=1 for update");}
    private String event(Actor actor,String action,String subject,Object details,String note){
        db.jdbc.update("update model_identity_registry set revision=revision+1 where id=1");String event=id();
        db.jdbc.update("insert into model_identity_events values (?,?,?,?,?,?,?,?)",event,revision(),now(),actor.id(),action,subject,json.write(details),note);
        audit.record(actor.id(),action,subject,note);return event;
    }
    public ModelIdentityView detail(String id){return view(db.one("select * from model_identities where id=?",id));}
    public ModelIdentityView readable(String id,Actor actor){var value=detail(id);if(!value.status.equals("PENDING")||(actor!=null&&actor.admin()))return value;
        String where="select count(*) from submission_model_assignments a join submissions s on s.id=a.submission_id join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where a.model_identity_id=? and ((s.status='SEALED' and v.status='PUBLISHED' and b.active=true)";
        var args=new ArrayList<Object>();args.add(id);if(actor!=null){where+=" or s.owner_id=?";args.add(actor.id());}where+=")";if(db.jdbc.queryForObject(where,Long.class,args.toArray())==0)throw ApiException.missing();return value;
    }
    private ModelIdentityView view(Map<String,Object> r){String id=str(r,"id");return new ModelIdentityView(id,str(r,"display_name"),str(r,"manufacturer"),str(r,"revision"),str(r,"variant"),str(r,"description"),str(r,"source_url"),str(r,"status"),str(r,"canonical_id"),"/models/"+id);}
    public ModelIdentityView canonical(String id){var value=detail(id);var seen=new HashSet<String>();while(value.canonicalId!=null){if(!seen.add(value.id)||seen.size()>32)throw ApiException.conflict("Invalid model merge chain");value=detail(value.canonicalId);}return value;}
    /** One registry read per board, not one query per artifact. */
    public Map<String,ModelIdentityView> canonicalIndex(){var all=new HashMap<String,ModelIdentityView>();db.jdbc.queryForList("select * from model_identities").forEach(r->{var v=view(r);all.put(v.id,v);});var result=new HashMap<String,ModelIdentityView>();for(var initial:all.values()){var v=initial;var seen=new HashSet<String>();while(v.canonicalId!=null){if(!seen.add(v.id)||seen.size()>32)throw ApiException.conflict("Invalid model merge chain");v=all.get(v.canonicalId);}result.put(initial.id,v);}return result;}
    public Set<String> family(String id){String target=canonical(id).id;var result=new TreeSet<String>();canonicalIndex().forEach((key,value)->{if(value.id.equals(target))result.add(key);});return result;}
    public PageResult<ModelIdentityView> list(String q,String status,int page,int size,Actor actor){
        int start=offset(page,size);if(q!=null&&q.length()>160)throw ApiException.bad("Search is too long");if(status!=null&&!Set.of("PENDING","CONFIRMED","MERGED").contains(status))throw ApiException.bad("Invalid model status");
        String where=" where "+(status==null?"m.status<>'MERGED'":"m.status=?");var args=new ArrayList<Object>();if(status!=null)args.add(status);
        if(actor==null||!actor.admin())where+=" and (m.status<>'PENDING' or exists(select 1 from submission_model_assignments a join submissions s on s.id=a.submission_id join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where a.model_identity_id=m.id and s.status='SEALED' and v.status='PUBLISHED' and b.active=true))";
        if(q!=null&&!q.isBlank()){
            String search=key(q);var matched=new TreeSet<String>();var index=canonicalIndex();
            for(var alias:db.jdbc.queryForList("select distinct model_identity_id from model_aliases where status='APPROVED' and locate(?,normalized_key)>0",search)){var target=index.get(str(alias,"model_identity_id"));if(target!=null)matched.add(target.id);}
            // Merged pending names have no approved alias row; their explicit reviewed correspondence remains searchable.
            for(var merged:db.jdbc.queryForList("select id,display_name from model_identities where status='MERGED'")){if(key(str(merged,"display_name")).contains(search))matched.add(index.get(str(merged,"id")).id);}
            where+=" and (locate(?,lower(m.display_name))>0 or locate(?,lower(m.manufacturer))>0";args.add(q.toLowerCase(Locale.ROOT));args.add(q.toLowerCase(Locale.ROOT));
            if(!matched.isEmpty()){where+=" or m.id in ("+slots(matched.size())+")";args.addAll(matched);}where+=")";
        }
        long total=db.jdbc.queryForObject("select count(*) from model_identities m"+where,Long.class,args.toArray());args.add(size);args.add(start);
        return new PageResult<>(db.jdbc.queryForList("select m.* from model_identities m"+where+" order by m.display_name,m.id limit ? offset ?",args.toArray()).stream().map(this::view).toList(),page,size,total,(int)((total+size-1)/size));
    }
    public Resolution resolve(String name,String provider,String explicit){
        validateName(name);String normalized=key(name),scope=namespace(provider);var candidates=new TreeMap<String,ModelIdentityView>();
        var rows=db.jdbc.queryForList("select distinct model_identity_id from model_aliases where normalized_key=? and status='APPROVED' and namespace in ('',?)",normalized,scope);
        for(var r:rows){var model=canonical(str(r,"model_identity_id"));if(model.status.equals("CONFIRMED"))candidates.put(model.id,model);}
        // An administrator may merge a pending spelling into an existing identity; retain its namespace.
        for(var r:db.jdbc.queryForList("select id from model_identities where pending_key=? and status='MERGED'",Json.hash(scope+"\n"+normalized))){var model=canonical(str(r,"id"));if(model.status.equals("CONFIRMED"))candidates.put(model.id,model);}
        var values=List.copyOf(candidates.values());
        if(explicit!=null&&!explicit.isBlank()){
            var model=canonical(explicit);
            boolean matches=candidates.containsKey(model.id)||(values.isEmpty()&&normalized.equals(key(model.displayName)));
            return new Resolution(matches?"RESOLVED":"CONFLICT",normalized,matches?model:null,values);
        }
        return new Resolution(values.size()==1?"RESOLVED":values.isEmpty()?"UNKNOWN":"AMBIGUOUS",normalized,values.size()==1?values.getFirst():null,values);
    }
    public List<Alias> aliases(String id){var ids=family(id);return db.jdbc.queryForList("select * from model_aliases where model_identity_id in ("+slots(ids.size())+") and status='APPROVED' order by namespace,alias,id",ids.toArray()).stream().map(r->new Alias(str(r,"id"),str(r,"alias"),str(r,"namespace"),str(r,"status"))).toList();}
    private static String slots(int n){return String.join(",",Collections.nCopies(n,"?"));}
    @Transactional public ModelIdentityView create(Actor actor,Input in){actor.requireAdmin();lock();validate(in);String id=id();db.jdbc.update("insert into model_identities values (?,?,?,?,?,?,?,'CONFIRMED',null,null,?,?)",id,in.displayName.strip(),in.manufacturer.strip(),in.revision.strip(),in.variant.strip(),in.description,in.sourceUrl,now(),now());addAlias(id,in.displayName,"");event(actor,"MODEL_IDENTITY_CREATED",id,Map.of("name",in.displayName),in.note);return detail(id);}
    private void validate(Input in){validateName(in.displayName);if(in.sourceUrl!=null&&!in.sourceUrl.isBlank()){try{var url=java.net.URI.create(in.sourceUrl);if(!Set.of("https","http").contains(url.getScheme())||url.getHost()==null||url.getUserInfo()!=null)throw new IllegalArgumentException();}catch(IllegalArgumentException e){throw ApiException.bad("Source URL must be an HTTP(S) URL without credentials");}}}
    @Transactional public ModelIdentityView update(Actor actor,String id,Input in){actor.requireAdmin();lock();validate(in);var old=detail(id);if(old.canonicalId!=null)throw ApiException.conflict("Edit the canonical model instead");String status=in.status==null?old.status:in.status;
        db.jdbc.update("update model_identities set display_name=?,manufacturer=?,revision=?,variant=?,description=?,source_url=?,status=?,updated_at=? where id=?",in.displayName.strip(),in.manufacturer.strip(),in.revision.strip(),in.variant.strip(),in.description,in.sourceUrl,status,now(),id);
        if(status.equals("CONFIRMED"))addAlias(id,in.displayName,"");String e=event(actor,"MODEL_IDENTITY_UPDATED",id,Map.of("before",old,"after",detail(id)),in.note);
        if(!old.status.equals(status)||!key(old.displayName).equals(key(in.displayName))||!old.revision.equals(in.revision.strip())||!old.variant.equals(in.variant.strip())||!old.manufacturer.equals(in.manufacturer.strip()))invalidate(e,affectedSnapshots(family(id)),"模型归属信息已更正，请等待新批次。");return detail(id);
    }
    private Alias addAlias(String id,String alias,String scope){validateName(alias);String normalized=key(alias),ns=namespace(scope);db.jdbc.update("insert into model_aliases values (?,?,?,?,?,'APPROVED',?) on duplicate key update status='APPROVED',alias=values(alias)",id(),id,alias.strip(),normalized,ns,now());var r=db.one("select * from model_aliases where model_identity_id=? and normalized_key=? and namespace=?",id,normalized,ns);return new Alias(str(r,"id"),str(r,"alias"),str(r,"namespace"),str(r,"status"));}
    @Transactional public Alias alias(Actor actor,String id,AliasInput in){actor.requireAdmin();lock();if(!detail(id).status.equals("CONFIRMED"))throw ApiException.bad("Only confirmed identities accept approved aliases");var alias=addAlias(id,in.alias,in.scope);event(actor,"MODEL_ALIAS_APPROVED",id,alias,in.note);return alias;}
    @Transactional public void revokeAlias(Actor actor,String id,String aliasId,String note){actor.requireAdmin();lock();var r=db.one("select * from model_aliases where id=? and model_identity_id=?",aliasId,id);db.jdbc.update("update model_aliases set status='REVOKED' where id=?",aliasId);event(actor,"MODEL_ALIAS_REVOKED",id,Map.of("alias",str(r,"alias")),note);}
    /** Called only from authorized writes. Unknown names become stable pending records. */
    @Transactional public ModelIdentityView assign(Actor actor,String submission,String name,String provider,String explicit){lock();var resolution=resolve(name,provider,explicit);if(resolution.status.equals("CONFLICT"))throw ApiException.bad("Selected model and declared name disagree; select a matching model or an approved alias");ModelIdentityView model=resolution.model;
        if(model==null){String pendingKey=Json.hash(namespace(provider)+"\n"+key(name));var matches=db.jdbc.queryForList("select id from model_identities where pending_key=? for update",pendingKey);
            if(matches.isEmpty()){String id=id();db.jdbc.update("insert into model_identities values (?,?,'','','','',null,'PENDING',null,?,?,?)",id,name.strip(),pendingKey,now(),now());model=detail(id);event(actor,"MODEL_IDENTITY_REQUESTED",id,Map.of("resolution",resolution.status),"Uploader declaration; identity unverified");}
            else model=canonical(str(matches.getFirst(),"id"));
        }
        db.jdbc.update("insert into submission_model_assignments values (?,?,?,?)",submission,model.id,resolution.status,now());event(actor,"MODEL_ASSIGNED",submission,Map.of("modelIdentityId",model.id,"basis",resolution.status),"Original artifact declaration retained");return model;
    }
    public ModelIdentityView forSubmission(String id){var rows=db.jdbc.queryForList("select model_identity_id from submission_model_assignments where submission_id=?",id);return rows.isEmpty()?null:canonical(str(rows.getFirst(),"model_identity_id"));}
    @Transactional public void replaceDeclaration(Actor actor,String submission,String name,String provider,String explicit,boolean associate) {
        actor.requireOwner(str(db.one("select owner_id from submissions where id=?",submission),"owner_id"));
        db.jdbc.update("delete from submission_model_assignments where submission_id=?",submission);
        if(associate && name!=null && !name.isBlank())assign(actor,submission,name,provider,explicit);
    }
    @Transactional public void metadataCorrected(Actor actor,String submission) {
        lock();
        String correction=event(actor,"SUBMISSION_METADATA_CORRECTED",submission,Map.of("submissionId",submission),"Uploader metadata revision recorded");
        invalidate(correction,snapshotsForSubmissions(Set.of(submission)),"作品的模型或推理强度已更正，请查看新批次。");
    }
    public static String catalogName(String display,String revision){String full=display+" · "+revision;return full.length()<=160?full:display;}
    public ModelIdentityView existing(String name,String provider){var resolution=resolve(name,provider,null);if(resolution.model!=null)return resolution.model;var rows=db.jdbc.queryForList("select id from model_identities where pending_key=?",Json.hash(namespace(provider)+"\n"+key(name)));return rows.isEmpty()?null:canonical(str(rows.getFirst(),"id"));}
    @Transactional public ModelIdentityView correct(Actor actor,String submission,AssignmentInput in){actor.requireAdmin();lock();db.one("select id from submissions where id=?",submission);var model=canonical(in.modelIdentityId);var previous=forSubmission(submission);var affected=snapshotsForSubmissions(Set.of(submission));
        db.jdbc.update("insert into submission_model_assignments values (?,?,'ADMIN_CORRECTION',?) on duplicate key update model_identity_id=values(model_identity_id),basis=values(basis),updated_at=values(updated_at)",submission,model.id,now());var details=new LinkedHashMap<String,Object>();details.put("previous",previous);details.put("model",model);
        String event=event(actor,"MODEL_ASSIGNMENT_CORRECTED",submission,details,in.note);invalidate(event,affected,"采用的作品模型归属已更正，请等待新批次。");return model;
    }
    @Transactional public ModelIdentityView linkCatalog(Actor actor,String catalog,AssignmentInput in){actor.requireAdmin();lock();var old=db.one("select * from model_catalog where id=?",catalog);var model=canonical(in.modelIdentityId);if(!model.status.equals("CONFIRMED"))throw ApiException.bad("Controlled catalog requires a confirmed identity");
        var ids=db.jdbc.queryForList("select i.submission_id from controlled_run_items i join controlled_runs r on r.id=i.run_id where r.model_id=? and i.submission_id is not null",catalog).stream().map(r->str(r,"submission_id")).collect(java.util.stream.Collectors.toSet());
        db.jdbc.update("update model_catalog set model_identity_id=? where id=?",model.id,catalog);String e=event(actor,"MODEL_CATALOG_LINKED",catalog,Map.of("before",Objects.toString(old.get("model_identity_id"),""),"after",model.id),in.note);var affected=snapshotsForSubmissions(ids);affected.addAll(snapshotsForCatalog(Set.of(catalog)));invalidate(e,affected,"受控模型的归属已更正，请等待新批次。");return model;
    }
    public MergePreview mergePreview(Actor actor,String source,String target){actor.requireAdmin();var old=detail(source);var to=canonical(target);if(old.canonicalId!=null||source.equals(to.id)||!to.status.equals("CONFIRMED"))throw ApiException.bad("Merge requires an unmerged source and a different confirmed target");var ids=family(source);return new MergePreview(source,to.id,count("submission_model_assignments",ids),count("model_catalog",ids),affectedSnapshots(ids).size(),revision());}
    private long count(String table,Set<String> ids){return db.jdbc.queryForObject("select count(*) from "+table+" where model_identity_id in ("+slots(ids.size())+")",Long.class,ids.toArray());}
    @Transactional public ModelIdentityView merge(Actor actor,String source,MergeInput in){actor.requireAdmin();lock();var preview=mergePreview(actor,source,in.targetId);if(preview.revision!=in.revision)throw ApiException.conflict("Model mappings changed; preview the merge again");var before=detail(source);var affected=affectedSnapshots(family(source));db.jdbc.update("update model_identities set status='MERGED',canonical_id=?,updated_at=? where id=?",preview.targetId,now(),source);String e=event(actor,"MODEL_IDENTITIES_MERGED",source,Map.of("before",before,"targetId",preview.targetId),in.note);invalidate(e,affected,"模型身份已归并，历史分数保留原口径，请使用新批次。");return detail(source);}
    @Transactional public ModelIdentityView undoMerge(Actor actor,String source,String note){actor.requireAdmin();lock();var current=detail(source);if(current.canonicalId==null)throw ApiException.conflict("This identity is not merged");if(detail(current.canonicalId).canonicalId!=null)throw ApiException.conflict("Undo later merges first");var previous=db.one("select * from model_identity_events where subject_id=? and action='MODEL_IDENTITIES_MERGED' order by revision desc limit 1",source);var before=json.read(json.tree(str(previous,"details_json")).get("before").toString(),ModelIdentityView.class);var affected=affectedSnapshots(family(source));db.jdbc.update("update model_identities set status=?,canonical_id=null,updated_at=? where id=?",before.status,now(),source);String e=event(actor,"MODEL_MERGE_REVERSED",source,Map.of("mergeEventId",str(previous,"id")),note);invalidate(e,affected,"模型归并已撤销，请等待更正批次。");return detail(source);}
    private Set<String> affectedSnapshots(Set<String> models){var args=models.toArray();var ids=db.jdbc.queryForList("select submission_id from submission_model_assignments where model_identity_id in ("+slots(models.size())+") union select i.submission_id from controlled_run_items i join controlled_runs r on r.id=i.run_id join model_catalog m on m.id=r.model_id where m.model_identity_id in ("+slots(models.size())+") and i.submission_id is not null",java.util.stream.Stream.concat(Arrays.stream(args),Arrays.stream(args)).toArray()).stream().map(r->str(r,"submission_id")).collect(java.util.stream.Collectors.toSet());var affected=snapshotsForSubmissions(ids);var catalogs=db.jdbc.queryForList("select id from model_catalog where model_identity_id in ("+slots(models.size())+")",models.toArray()).stream().map(r->str(r,"id")).collect(java.util.stream.Collectors.toSet());affected.addAll(snapshotsForCatalog(catalogs));return affected;}
    private Set<String> snapshotsForCatalog(Set<String> catalogs){var result=new HashSet<String>();if(catalogs.isEmpty())return result;for(var snapshot:db.jdbc.queryForList("select id,platform_json from ranking_snapshots")){for(var row:json.tree(str(snapshot,"platform_json")).path("entries")){String catalog=row.path("identity").path("key").asText().split(":",2)[0];if(catalogs.contains(catalog)){result.add(str(snapshot,"id"));break;}}}return result;}
    private Set<String> snapshotsForSubmissions(Set<String> ids){var result=new HashSet<String>();if(ids.isEmpty())return result;for(var snapshot:db.jdbc.queryForList("select id,evidence_json from ranking_snapshots")){for(var value:json.tree(str(snapshot,"evidence_json")).path("submissions")){if(ids.contains(value.asText())){result.add(str(snapshot,"id"));break;}}}return result;}
    private void invalidate(String event,Set<String> snapshots,String reason){for(String snapshot:snapshots)db.jdbc.update("insert into ranking_identity_corrections values (?,?,?,?,?)",id(),snapshot,event,now(),reason);}
    public BackfillPreview backfillPreview(Actor actor){actor.requireAdmin();long count=db.jdbc.queryForObject("select count(*) from effective_submissions s left join submission_model_assignments a on a.submission_id=s.id where a.submission_id is null and s.model_association_enabled=true and s.model_rank_eligible=true",Long.class);long catalog=db.jdbc.queryForObject("select count(*) from model_catalog where model_identity_id is null",Long.class);var items=new ArrayList<BackfillItem>();for(var r:db.jdbc.queryForList("select s.id,s.run_config_json from effective_submissions s left join submission_model_assignments a on a.submission_id=s.id where a.submission_id is null and s.model_association_enabled=true and s.model_rank_eligible=true order by s.created_at,s.id limit 100")){var run=json.read(str(r,"run_config_json"),RunConfig.class);items.add(new BackfillItem(str(r,"id"),run.model(),run.provider(),resolve(run.model(),run.provider(),null)));}return new BackfillPreview(count,catalog,items);}
    @Transactional public BackfillPreview backfill(Actor actor,BackfillInput in){actor.requireAdmin();lock();for(var item:backfillPreview(actor).items.stream().limit(in.limit).toList())assign(actor,item.submissionId,item.declaredModel,item.provider,null);
        for(var r:db.jdbc.queryForList("select * from model_catalog where model_identity_id is null order by created_at,id limit ?",in.limit)){
            // Controlled entries already have an administrator-specified fixed revision; never infer it from a floating alias.
            var model=create(actor,new Input(catalogName(str(r,"display_name"),str(r,"revision")),str(r,"provider"),str(r,"revision"),"","Imported controlled execution configuration",null,"CONFIRMED",in.note));
            db.jdbc.update("update model_catalog set model_identity_id=? where id=?",model.id,str(r,"id"));
        }event(actor,"MODEL_IDENTITY_BACKFILL", "registry",Map.of("limit",in.limit),in.note);return backfillPreview(actor);
    }
}
