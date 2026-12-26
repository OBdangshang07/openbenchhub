package io.openbenchhub.community;

import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.controlled.SuiteService;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;
import static io.openbenchhub.common.Db.*;

/** The edge rewrites human public routes here; the exact deployed frontend supplies the SPA shell. */
@RestController public class PublicPageController {
    private final Db db;private final ModelIdentityService models;private final SuiteService suites;private final String origin,shellUrl;
    private final HttpClient http=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
    private volatile String shell;private volatile Instant shellUntil=Instant.EPOCH;
    public PublicPageController(Db db,ModelIdentityService models,SuiteService suites,@Value("${app.frontend-base-url}")String origin,@Value("${app.spa-shell-url:http://frontend:8080/index.html}")String shellUrl){this.db=db;this.models=models;this.suites=suites;this.origin=origin;this.shellUrl=shellUrl;}
    private synchronized String shell(){
        if(shell!=null&&Instant.now().isBefore(shellUntil))return shell;
        try{var res=http.send(java.net.http.HttpRequest.newBuilder(URI.create(shellUrl)).timeout(Duration.ofSeconds(5)).GET().build(),HttpResponse.BodyHandlers.ofString());
            if(res.statusCode()!=200||res.body().length()>100000||!res.body().contains("</head>")||!res.body().contains("id=\"app\""))throw new IllegalStateException();
            shell=res.body();shellUntil=Instant.now().plusSeconds(5);return shell;
        }catch(Exception ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"PAGE_UNAVAILABLE","页面暂时无法加载，请稍后重试。");}
    }
    private record Meta(String title,String description) {}
    private Meta meta(String path){
        var names=Map.of("/","AI 基准社区","/explore","基准库","/rankings","全站排行榜","/models","模型目录","/suites","基准集","/agent","Agent 接入","/collections","专题合集");
        if(names.containsKey(path))return new Meta(names.get(path),"收集、运行和分享 AI 测试基准，查看模型作品、匿名对比与可追溯的排行榜。");
        String[] p=path.split("/");
        if(path.matches("/b/[a-z0-9_-]+(/v/[A-Za-z0-9._-]+)?")) {
            String sql="select v.title,json_unquote(json_extract(v.spec_json,'$.summary')) summary from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where b.active=true and v.status='PUBLISHED' and b.slug=?";
            var row=p.length==5?db.one(sql+" and v.number=?",p[2],p[4]):db.one(sql+" order by v.published_at desc,v.id desc limit 1",p[2]);return new Meta(str(row,"title"),str(row,"summary"));
        }
        if(path.matches("/models/[0-9a-f-]{36}")){var model=models.readable(p[2],null);return new Meta(model.displayName(),model.description().isBlank()?"查看这个模型在各项基准中的作品、覆盖情况和成绩。":model.description());}
        if(path.matches("/suites/[0-9a-f-]{36}")){var row=db.one("select title from benchmark_suites where id=? and status='PUBLISHED'",p[2]);return new Meta(str(row,"title"),"查看基准集的测试项目与独立排行榜。");}
        if(path.matches("/submissions/[0-9a-f-]{36}")){var row=db.one("select v.title from submissions s join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where s.id=? and s.status='SEALED' and v.status='PUBLISHED' and b.active=true",p[2]);return new Meta(str(row,"title")+" · 作品","查看用户提交的真实作品及其评测结果；模型身份来自上传者声明。");}
        if(path.matches("/collections/[0-9a-f-]{36}")){var suite=suites.detail(suites.resolveCollectionId(p[2]),null);return new Meta(suite.title(),suite.definition().description());}
        throw ApiException.missing();
    }
    private static String escape(String value){return HtmlUtils.htmlEscape(Objects.toString(value,""));}
    @GetMapping(value="/public-page/**",produces="text/html;charset=UTF-8") public ResponseEntity<String> page(HttpServletRequest req){
        String path=req.getRequestURI().substring("/public-page".length());if(path.isEmpty())path="/";Meta meta;int status=200;
        if(path.equals("/collections"))return ResponseEntity.status(HttpStatus.PERMANENT_REDIRECT).location(URI.create(origin+"/suites"+(req.getQueryString()==null?"":"?"+req.getQueryString()))).build();
        if(path.matches("/collections/[0-9a-f-]{36}")){
            try{var suite=suites.detail(suites.resolveCollectionId(path.substring("/collections/".length())),null);return ResponseEntity.status(HttpStatus.PERMANENT_REDIRECT).location(URI.create(origin+"/suites/"+suite.id())).build();}
            catch(ApiException ex){if(ex.status!=HttpStatus.NOT_FOUND)throw ex;}
        }
        try{meta=meta(path);}catch(ApiException ex){if(ex.status!=HttpStatus.NOT_FOUND)throw ex;status=404;meta=new Meta("内容不存在","该内容尚未公开或已不可用。");}
        String title=escape(meta.title+" · OpenBenchHub"),description=escape(meta.description==null?"":meta.description.substring(0,Math.min(240,meta.description.length()))),url=escape(origin+path);
        String head="<title>"+title+"</title><meta name=\"description\" content=\""+description+"\"><link rel=\"canonical\" href=\""+url+"\"><meta property=\"og:title\" content=\""+title+"\"><meta property=\"og:description\" content=\""+description+"\"><meta property=\"og:url\" content=\""+url+"\"><meta property=\"og:type\" content=\"website\"><meta property=\"og:site_name\" content=\"OpenBenchHub\"><meta name=\"twitter:card\" content=\"summary\">"+(status==404?"<meta name=\"robots\" content=\"noindex\">":"");
        String html=shell().replaceAll("(?is)<title>.*?</title>","").replaceAll("(?is)<meta\\s+[^>]*(?:name=[\"'](?:description|twitter:[^\"']+)[\"']|property=[\"']og:[^\"']+[\"'])[^>]*>","").replaceAll("(?is)<link\\s+[^>]*rel=[\"']canonical[\"'][^>]*>","").replace("</head>",head+"</head>");
        return ResponseEntity.status(status).cacheControl(CacheControl.noCache()).body(html);
    }
    @GetMapping(value="/robots.txt",produces="text/plain")public String robots(){return "User-agent: *\nDisallow: /admin\nDisallow: /me\nDisallow: /new\nDisallow: /login\nDisallow: /register\nDisallow: /reset-password\nDisallow: /account/\nDisallow: /api/\nSitemap: "+origin+"/sitemap.xml\n";}
    @GetMapping(value="/sitemap.xml",produces="application/xml;charset=UTF-8")public String sitemap(){
        var urls=new LinkedHashSet<>(List.of("/","/explore","/rankings","/models","/suites","/agent"));
        for(var r:db.jdbc.queryForList("select b.slug,v.number from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.status='PUBLISHED' and b.active=true order by v.published_at desc limit 20000")){urls.add("/b/"+r.get("slug"));urls.add("/b/"+r.get("slug")+"/v/"+r.get("number"));}
        for(String id:db.jdbc.queryForList("select id from benchmark_suites where status='PUBLISHED' order by created_at desc limit 2000",String.class))urls.add("/suites/"+id);
        for(String id:db.jdbc.queryForList("select id from model_identities where status='CONFIRMED' order by created_at desc limit 2000",String.class))urls.add("/models/"+id);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"+urls.stream().map(p->"<url><loc>"+escape(origin+p)+"</loc></url>").collect(java.util.stream.Collectors.joining())+"</urlset>";
    }
}
