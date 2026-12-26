package io.openbenchhub.community;

import io.openbenchhub.common.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

@Service
public class ReleaseService {
    public record Manifest(String version,String title,String summary,List<String> changes) {}
    public record Release(String version,String title,String summary,List<String> changes,Instant publishedAt) {}
    private final Db db;private final Json json;private final boolean enabled;
    public ReleaseService(Db db,Json json,@Value("${app.releases.enabled:true}")boolean enabled) {this.db=db;this.json=json;this.enabled=enabled;}
    @Bean ApplicationRunner releaseActivation(ReleaseService service) {return args->{if(enabled)service.activateCurrent();};}
    @Scheduled(initialDelay=300000,fixedDelay=300000)
    public void retryDelivery() {if(enabled)deliver(currentManifest().version());}
    private Manifest currentManifest() {
        try(var input=new ClassPathResource("releases/current.json").getInputStream()) {return json.read(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8),Manifest.class);}
        catch(java.io.IOException e){throw new IllegalStateException("Cannot load release manifest",e);}
    }
    @Transactional public void activateCurrent() {activate(currentManifest());}
    @Transactional public void activate(Manifest in) {
        if(in.version()==null || !in.version().matches("[0-9]+\\.[0-9]+\\.[0-9]+") || in.version().length()>40 || in.title()==null || in.title().isBlank() || in.title().length()>160 || in.summary()==null || in.summary().length()>2000 || in.changes()==null || in.changes().isEmpty())throw ApiException.bad("Invalid release manifest");
        db.jdbc.update("insert into site_releases values (?,?,?,?,?) on duplicate key update version=version",in.version(),in.title(),in.summary(),json.write(in.changes()),now());
        var existing=detail(in.version());
        if(!existing.title().equals(in.title()) || !existing.summary().equals(in.summary()) || !existing.changes().equals(in.changes()))throw ApiException.conflict("Published release announcements are immutable; use a new version");
        deliver(in.version());
    }
    public void deliver(String version) {
        var r=detail(version);
        db.jdbc.update("insert ignore into notifications(id,user_id,title,message,href,created_at,read_at,release_version) select uuid(),u.id,?,?,?,?,null,? from user_accounts u where u.disabled=false and u.created_at<=? and not exists (select 1 from notifications n where n.user_id=u.id and n.release_version=?)",
            "OpenBenchHub "+r.version()+" 更新公告",r.summary(),"/updates/"+r.version(),java.sql.Timestamp.from(r.publishedAt()),version,java.sql.Timestamp.from(r.publishedAt()),version);
    }
    @EventListener @Transactional public void newAccount(Audit.Recorded event) {
        if(!event.action().equals("USER_REGISTERED"))return;
        var releases=list(0,1).items();if(releases.isEmpty())return;var r=releases.getFirst();
        db.jdbc.update("insert ignore into notifications(id,user_id,title,message,href,created_at,read_at,release_version) values (?,?,?,?,?,?,null,?)",id(),event.subject(),"欢迎使用 OpenBenchHub "+r.version(),r.summary(),"/updates/"+r.version(),now(),r.version());
    }
    public Release detail(String version) {
        var r=db.one("select * from site_releases where version=?",version);
        return new Release(str(r,"version"),str(r,"title"),str(r,"summary"),List.of(json.read(str(r,"body"),String[].class)),instant(r,"published_at"));
    }
    public PageResult<Release> list(int page,int size) {
        int offset=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from site_releases",Long.class);
        var items=db.jdbc.queryForList("select version from site_releases order by published_at desc,version desc limit ? offset ?",size,offset).stream().map(r->detail(str(r,"version"))).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
}
