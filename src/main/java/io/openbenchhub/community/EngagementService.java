package io.openbenchhub.community;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import static io.openbenchhub.common.Db.*;

/** Activity measures interest, never evaluation quality or leaderboard eligibility. */
@Service
public class EngagementService {
    public enum TargetType { BENCHMARK, SUITE, SUBMISSION }
    public record Stats(String id, TargetType type, long views, long likes, long bookmarks,
        boolean likedByMe, long popularityScore) {}
    private final Db db;
    public EngagementService(Db db) { this.db=db; }
    private String publicTarget(TargetType type,String id) {
        if(id==null || !id.matches("[0-9a-f-]{36}"))throw ApiException.missing();
        return switch(type) {
            case BENCHMARK -> str(db.one("select b.id from benchmarks b where b.id=? and b.active=true and exists (select 1 from benchmark_versions v where v.benchmark_id=b.id and v.status='PUBLISHED')",id),"id");
            case SUITE -> str(db.one("select slug from benchmark_suites where id=? and status='PUBLISHED'",id),"slug");
            case SUBMISSION -> str(db.one("select s.id from submissions s join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where s.id=? and s.status='SEALED' and v.status='PUBLISHED' and b.active=true",id),"id");
        };
    }
    public Stats stats(TargetType type,String id,Actor actor) {
        return read(type,id,publicTarget(type,id),actor);
    }
    private Stats read(TargetType type,String id,String target,Actor actor) {
        var counts=db.jdbc.queryForList("select view_count,like_count from content_metrics where target_type=? and target_id=?",type.name(),target);
        long views=counts.isEmpty()?0:((Number)counts.getFirst().get("view_count")).longValue();
        long likes=counts.isEmpty()?0:((Number)counts.getFirst().get("like_count")).longValue();
        long bookmarks=type==TargetType.BENCHMARK?db.jdbc.queryForObject("select count(*) from bookmarks where benchmark_id=?",Long.class,target):0;
        boolean liked=actor!=null && db.jdbc.queryForObject("select count(*) from content_likes where target_type=? and target_id=? and user_id=?",Integer.class,type.name(),target,actor.id())>0;
        return new Stats(id,type,views,likes,bookmarks,liked,views+5*likes+10*bookmarks);
    }
    /** One query per catalog page; all ids originate from the published catalog. */
    public Map<String,Stats> benchmarkCounts(List<String> ids) {
        if(ids.isEmpty())return Map.of();
        String placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));
        var rows=db.jdbc.queryForList("select b.id,coalesce(m.view_count,0) views,coalesce(m.like_count,0) likes,coalesce(f.bookmarks,0) bookmarks from benchmarks b left join content_metrics m on m.target_type='BENCHMARK' and m.target_id=b.id left join (select benchmark_id,count(*) bookmarks from bookmarks group by benchmark_id) f on f.benchmark_id=b.id where b.id in ("+placeholders+")",ids.toArray());
        var result=new HashMap<String,Stats>();
        for(var r:rows) {
            String id=str(r,"id");long views=((Number)r.get("views")).longValue(),likes=((Number)r.get("likes")).longValue(),bookmarks=((Number)r.get("bookmarks")).longValue();
            result.put(id,new Stats(id,TargetType.BENCHMARK,views,likes,bookmarks,false,views+5*likes+10*bookmarks));
        }
        return result;
    }
    private void lock(TargetType type,String target) {
        db.jdbc.update("insert into content_metrics(target_type,target_id) values (?,?) on duplicate key update target_id=target_id",type.name(),target);
        db.one("select target_id from content_metrics where target_type=? and target_id=? for update",type.name(),target);
    }
    @Transactional public Stats view(TargetType type,String id,String viewerHash,Actor actor) {
        String target=publicTarget(type,id);lock(type,target);
        int added=db.jdbc.update("insert ignore into content_views values (?,?,?,?)",type.name(),target,viewerHash,LocalDate.now(ZoneOffset.UTC));
        if(added>0)db.jdbc.update("update content_metrics set view_count=view_count+1 where target_type=? and target_id=?",type.name(),target);
        return read(type,id,target,actor);
    }
    @Transactional public Stats like(TargetType type,String id,Actor actor,boolean enabled) {
        String target=publicTarget(type,id);lock(type,target);
        int changed=enabled?db.jdbc.update("insert ignore into content_likes values (?,?,?,?)",type.name(),target,actor.id(),now()):
            db.jdbc.update("delete from content_likes where target_type=? and target_id=? and user_id=?",type.name(),target,actor.id());
        if(changed>0)db.jdbc.update("update content_metrics set like_count=like_count+? where target_type=? and target_id=?",enabled?1:-1,type.name(),target);
        return read(type,id,target,actor);
    }
    @Scheduled(initialDelay=3600000,fixedDelay=86400000)
    public void cleanupViews() {
        // Receipts are temporary; aggregate counts survive cleanup.
        db.jdbc.update("delete from content_views where viewed_on < ? limit 10000",LocalDate.now(ZoneOffset.UTC).minusDays(3));
    }
}
