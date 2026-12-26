package io.openbenchhub.community;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController
public class AdminWorkbenchController {
    private final Db db;
    public AdminWorkbenchController(Db db){this.db=db;}
    public record Item(String id,String kind,String title,String href,Instant createdAt) {}
    public record Workbench(long pendingVersions,long pendingSuites,long pendingModels,long openReports,List<Item> items) {}
    private long count(String table,String where){return db.jdbc.queryForObject("select count(*) from "+table+" where "+where,Long.class);}
    @GetMapping("/api/v1/admin/workbench") public Workbench get(@AuthenticationPrincipal Actor actor){actor.requireAdmin();
        String union="select id,'VERSION' kind,title,concat('/admin/reviews?version=',id) href,created_at from benchmark_versions where status='IN_REVIEW' union all select id,'SUITE',title,concat('/admin/suite-reviews?suite=',id),created_at from benchmark_suites where status='IN_REVIEW' union all select id,'MODEL',display_name,concat('/admin/model-identities?model=',id),created_at from model_identities where status='PENDING' union all select id,'REPORT','用户举报',concat('/admin/reports?report=',id),created_at from content_reports where status='OPEN'";
        var items=db.jdbc.queryForList("select * from ("+union+") pending order by created_at,id limit 20").stream().map(r->new Item(str(r,"id"),str(r,"kind"),str(r,"title"),str(r,"href"),instant(r,"created_at"))).toList();
        return new Workbench(count("benchmark_versions","status='IN_REVIEW'"),count("benchmark_suites","status='IN_REVIEW'"),count("model_identities","status='PENDING'"),count("content_reports","status='OPEN'"),items);
    }
}
