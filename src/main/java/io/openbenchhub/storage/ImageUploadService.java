package io.openbenchhub.storage;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Durable upload sessions. Request bodies and file hashing are streamed, never readAllBytes. */
@Service
public class ImageUploadService {
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    public static final long CHUNK=8L*1024*1024;
    private final Db db;private final Json json;private final Assets assets;private final AssetService assetService;
    private final ImageSets imageSets;private final S3Mirror s3;private final Path root;private final TransactionTemplate tx;
    private final long maxSet,maxImage,minFree;private final int maxCount;private final String worker;
    public ImageUploadService(Db db,Json json,Assets assets,AssetService assetService,ImageSets imageSets,S3Mirror s3,PlatformTransactionManager tm,
        @Value("${app.storage-root}") String root,@Value("${app.images.max-set-bytes:536870912}") long maxSet,
        @Value("${app.images.max-image-bytes:26214400}") long maxImage,@Value("${app.images.max-count:500}") int maxCount,
        @Value("${app.images.min-free-bytes:1073741824}") long minFree,@Value("${app.images.processor-url:}") String worker) {
        this.db=db;this.json=json;this.assets=assets;this.assetService=assetService;this.imageSets=imageSets;this.s3=s3;
        this.root=Path.of(root).toAbsolutePath().normalize();this.maxSet=maxSet;this.maxImage=maxImage;this.maxCount=maxCount;this.minFree=minFree;
        this.worker=worker;this.tx=new TransactionTemplate(tm);this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    public record FileInput(@NotBlank @Size(max=180) String filename,@Min(1) long sizeBytes,@Pattern(regexp="[0-9a-f]{64}") String sha256) {}
    public record Input(@Pattern(regexp="RESOURCE|SUBMISSION") @NotNull String purpose,@NotEmpty @Size(max=500) List<@Valid FileInput> files) {}
    public record Part(int fileIndex,int partNumber,long sizeBytes,String sha256) {}
    public record View(String id,String status,long totalBytes,long uploadedBytes,long chunkBytes,List<FileInput> files,List<Part> parts,
        Instant expiresAt,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String error,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) AssetService.AssetView asset) {}
    public record Capabilities(boolean enabled,long maxSetBytes,long maxImageBytes,int maxImages,long chunkBytes,String storage) {}
    public Capabilities capabilities(){return new Capabilities(!worker.isBlank(),maxSet,maxImage,maxCount,CHUNK,s3.enabled()?"S3":"LOCAL");}
    private void scope(Actor actor,String purpose){actor.requireScope(purpose.equals("RESOURCE")?"benchmarks:write":"submissions:write");}
    public View create(Actor actor,String key,Input input) {
        if(worker.isBlank())throw ApiException.conflict("图片处理服务尚未启用。");
        scope(actor,input.purpose);
        if(key==null||!key.matches("[A-Za-z0-9_-]{8,80}"))throw ApiException.bad("需要有效的 Idempotency-Key");
        var seen=new HashSet<String>();long total=0;boolean zip=input.files.size()==1&&input.files.getFirst().filename.toLowerCase(Locale.ROOT).endsWith(".zip");
        if(input.files.size()>maxCount)throw ApiException.bad("图片数量超过限制");
        for(var f:input.files){LocalStorage.validatePath(f.filename);if(!seen.add(java.text.Normalizer.normalize(f.filename,java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT)))throw ApiException.bad("文件名重复");
            if(!zip&&!f.filename.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp)$"))throw ApiException.bad("请选择 JPG、PNG、WebP，或单个 ZIP");
            if(f.sizeBytes> (zip?maxSet:maxImage))throw ApiException.bad("文件超过容量限制："+f.filename);
            total=Math.addExact(total,f.sizeBytes);if(total>maxSet)throw ApiException.bad("图片集超过容量限制");}
        // Peak space includes chunks, assembly, originals, archive and derived previews.
        long bytes=total,reserve=(zip?total*3+2*maxSet:total*5)+64L*1024*1024;String requestHash=Json.hash(json.canonical(input));
        return tx.execute(t->{
            policy.active(actor);
            db.one("select id from image_storage_guard where id=1 for update");
            var existing=db.jdbc.queryForList("select id,request_hash from image_uploads where owner_id=? and idempotency_key=?",actor.id(),key);
            if(!existing.isEmpty()){if(!requestHash.equals(Db.str(existing.getFirst(),"request_hash")))throw ApiException.conflict("上传键已用于其他文件");return view(actor,Db.str(existing.getFirst(),"id"));}
            policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.UPLOAD_FILES,1);
            policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.UPLOAD_BYTES,bytes);
            var usage=assetService.usage(actor);
            long sessions=db.jdbc.queryForObject("select count(*) from image_uploads where owner_id=? and status in ('UPLOADING','QUEUED','PROCESSING')",Long.class,actor.id());
            if(usage.assetCount()+sessions>=usage.limitCount()||reserve>usage.limitBytes()-usage.usedBytes())throw ApiException.conflict("账户剩余空间不足；包含原图、预览及上传预留空间。");
            try {long global=db.jdbc.queryForObject("select coalesce(sum(reserved_bytes),0) from image_uploads where status in ('UPLOADING','QUEUED','PROCESSING')",Long.class);
                if(Files.getFileStore(root).getUsableSpace()<minFree+reserve+global)throw ApiException.conflict("服务器暂时没有足够的上传空间，请稍后重试。");
                String id=Db.id();Path dir=incoming(id);Files.createDirectories(dir);Files.writeString(dir.resolve("request.json"),json.write(input),StandardOpenOption.CREATE_NEW);
                db.jdbc.update("insert into image_uploads(id,owner_id,purpose,idempotency_key,request_hash,files_json,total_bytes,reserved_bytes,status,created_at,updated_at,expires_at) values(?,?,?,?,?,?,?,?,'UPLOADING',?,?,?)",id,actor.id(),input.purpose,key,requestHash,json.write(input.files),bytes,reserve,Db.now(),Db.now(),java.sql.Timestamp.from(Instant.now().plus(Duration.ofHours(48))));
                return view(actor,id);
            }catch(IOException ex){throw new IllegalStateException("无法创建上传会话",ex);}
        });
    }
    private Path incoming(String id){if(!id.matches("[0-9a-f-]{36}"))throw ApiException.missing();return root.resolve("image-uploads").resolve(id);}
    private Map<String,Object> owned(Actor actor,String id,boolean lock){var r=db.one("select * from image_uploads where id=?"+(lock?" for update":""),id);if(!actor.id().equals(Db.str(r,"owner_id")))throw ApiException.missing();scope(actor,Db.str(r,"purpose"));return r;}
    private List<FileInput> files(Map<String,Object> row){return List.of(json.read(Db.str(row,"files_json"),FileInput[].class));}
    private void active(Map<String,Object> r){if(!"UPLOADING".equals(Db.str(r,"status"))||Db.instant(r,"expires_at").isBefore(Instant.now()))throw ApiException.conflict("上传会话已结束或过期");}
    public View view(Actor actor,String id){var r=owned(actor,id,false);var parts=db.jdbc.queryForList("select * from image_upload_parts where upload_id=? order by file_index,part_number",id).stream().map(p->new Part(((Number)p.get("file_index")).intValue(),((Number)p.get("part_number")).intValue(),((Number)p.get("size_bytes")).longValue(),Db.str(p,"sha256"))).toList();
        var a=Db.str(r,"asset_id");return new View(id,Db.str(r,"status"),((Number)r.get("total_bytes")).longValue(),parts.stream().mapToLong(Part::sizeBytes).sum(),CHUNK,files(r),parts,Db.instant(r,"expires_at"),Db.str(r,"error_message"),a==null?null:assets.findById(a).map(assetService::view).orElse(null));}
    public View put(Actor actor,String id,int file,int part,InputStream source) {
        return tx.execute(t->{var r=owned(actor,id,true);active(r);var list=files(r);if(file<0||file>=list.size()||part<0||part>=(list.get(file).sizeBytes+CHUNK-1)/CHUNK)throw ApiException.bad("无效分片编号");
            long expected=Math.min(CHUNK,list.get(file).sizeBytes-part*CHUNK);Path temp=null;
            try {temp=Files.createTempFile(incoming(id),"chunk-",".tmp");long received=0;
                try(var out=Files.newOutputStream(temp)){byte[] b=new byte[65536];int n;while((n=source.read(b))!=-1){received+=n;if(received>expected)throw ApiException.bad("分片大小不正确");out.write(b,0,n);}}
                if(received!=expected)throw ApiException.bad("分片不完整");String hash=Json.hash(temp);
                var old=db.jdbc.queryForList("select sha256 from image_upload_parts where upload_id=? and file_index=? and part_number=?",id,file,part);
                if(!old.isEmpty()){if(!hash.equals(Db.str(old.getFirst(),"sha256")))throw ApiException.conflict("已有分片内容不同，请重新创建上传");}
                else {Files.move(temp,incoming(id).resolve(file+"-"+part+".part"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);db.jdbc.update("insert into image_upload_parts values(?,?,?,?,?)",id,file,part,received,hash);}
                db.jdbc.update("update image_uploads set updated_at=? where id=?",Db.now(),id);return view(actor,id);
            }catch(IOException ex){throw new IllegalStateException("分片保存失败",ex);}finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(IOException ignored){}}
        });
    }
    private long expected(Map<String,Object> r,int file,int part){var fs=files(r);if(file<0||file>=fs.size()||part<0||part>=(fs.get(file).sizeBytes+CHUNK-1)/CHUNK)throw ApiException.bad("无效分片编号");return Math.min(CHUNK,fs.get(file).sizeBytes-part*CHUNK);}
    public S3Mirror.SignedPart sign(Actor actor,String id,int file,int part){var r=owned(actor,id,false);active(r);if(!s3.enabled())throw ApiException.bad("未启用对象存储直传");return s3.signPart(id,file,part,expected(r,file,part));}
    public View confirm(Actor actor,String id,int file,int part)throws IOException {var r=owned(actor,id,false);active(r);try(var in=s3.part(id,file,part,expected(r,file,part))){return put(actor,id,file,part,in);}}
    public View complete(Actor actor,String id){return tx.execute(t->{var r=owned(actor,id,true);if(Set.of("READY","QUEUED","PROCESSING").contains(Db.str(r,"status")))return view(actor,id);active(r);
        long count=files(r).stream().mapToLong(f->(f.sizeBytes+CHUNK-1)/CHUNK).sum();if(db.jdbc.queryForObject("select count(*) from image_upload_parts where upload_id=?",Long.class,id)!=count)throw ApiException.conflict("尚有文件未上传完成");
        db.jdbc.update("update image_uploads set status='QUEUED',updated_at=? where id=?",Db.now(),id);return view(actor,id);});}
    public void cancel(Actor actor,String id){tx.executeWithoutResult(t->{var r=owned(actor,id,true);if("READY".equals(Db.str(r,"status"))||"PROCESSING".equals(Db.str(r,"status")))throw ApiException.conflict("处理中的图片集不能取消；请等待处理结束");db.jdbc.update("update image_uploads set status='CANCELED',updated_at=? where id=?",Db.now(),id);});}
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3000,initialDelay=10000)
    public void processQueue(){if(worker.isBlank())return;
        var job=tx.execute(t->{var rows=db.jdbc.queryForList("select * from image_uploads where status='QUEUED' order by updated_at limit 1 for update skip locked");if(rows.isEmpty())return null;var r=rows.getFirst();db.jdbc.update("update image_uploads set status='PROCESSING',updated_at=? where id=?",Db.now(),Db.str(r,"id"));return r;});
        if(job==null)return;String id=Db.str(job,"id");
        try {
            var response=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build().send(HttpRequest.newBuilder(URI.create(worker+"/process")).timeout(Duration.ofMinutes(15)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.write(Map.of("id",id)))).build(),HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()==503){tx.executeWithoutResult(t->db.jdbc.update("update image_uploads set status='QUEUED',updated_at=? where id=? and status='PROCESSING'",Db.now(),id));return;}
            if(response.statusCode()!=200)throw new IOException(json.tree(response.body()).path("message").asText("图片处理失败"));
            var manifest=json.read(response.body(),ImageSets.Manifest.class);Path directory=root.resolve(id);long physical;
            try(var paths=Files.walk(directory)){physical=paths.filter(Files::isRegularFile).mapToLong(p->{try{return Files.size(p);}catch(IOException e){throw new UncheckedIOException(e);}}).sum();}
            long used=physical;String hash=Json.hash(directory.resolve("blob"));long size=Files.size(directory.resolve("blob"));
            if(manifest.items().isEmpty()||manifest.items().size()>maxCount||manifest.originalBytes()>maxSet||physical>((Number)job.get("reserved_bytes")).longValue())throw new IOException("图片处理结果超过预留容量；请减少图片集大小");
            s3.upload(id,directory);
            tx.executeWithoutResult(t->{db.one("select id from user_accounts where id=? for update",Db.str(job,"owner_id"));var row=db.one("select status from image_uploads where id=? for update",id);if(!"PROCESSING".equals(Db.str(row,"status")))throw ApiException.conflict("上传状态已改变");
                var asset=new Asset();asset.id=id;asset.ownerId=Db.str(job,"owner_id");asset.purpose=Db.str(job,"purpose");asset.filename=files(job).size()==1&&files(job).getFirst().filename.toLowerCase(Locale.ROOT).endsWith(".zip")?Path.of(files(job).getFirst().filename).getFileName().toString():"images.zip";asset.mediaType="application/zip";asset.sha256=hash;asset.sizeBytes=size;asset.storageBytes=used;assets.saveAndFlush(asset);
                String canonical=json.canonical(manifest);db.jdbc.update("insert into image_sets values(?,?,?,?,?)",id,canonical,Json.hash(canonical),manifest.items().size(),manifest.originalBytes());db.jdbc.update("update image_uploads set status='READY',asset_id=?,updated_at=?,error_message=null where id=?",id,Db.now(),id);});
        }catch(Exception ex){tx.executeWithoutResult(t->db.jdbc.update("update image_uploads set status='FAILED',error_message=?,updated_at=? where id=? and status='PROCESSING'",Optional.ofNullable(ex.getMessage()).orElse("图片处理失败").substring(0,Math.min(1800,Optional.ofNullable(ex.getMessage()).orElse("图片处理失败").length())),Db.now(),id));}
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000,initialDelay=60000)
    public void cleanup(){
        tx.executeWithoutResult(t->{db.jdbc.update("update image_uploads set status='EXPIRED',updated_at=? where status='UPLOADING' and expires_at<?",Db.now(),Db.now());
            // Worker request has a bounded 15-minute timeout; late results cannot publish after status changes.
            db.jdbc.update("update image_uploads set status='FAILED',error_message='图片处理超时，请重新上传',updated_at=? where status='PROCESSING' and updated_at<?",Db.now(),java.sql.Timestamp.from(Instant.now().minus(Duration.ofMinutes(20))));});
        for(var r:db.jdbc.queryForList("select id,status from image_uploads where status in ('READY','CANCELED','FAILED','EXPIRED') and updated_at<? limit 100",java.sql.Timestamp.from(Instant.now().minus(Duration.ofMinutes(25))))) {
            String id=Db.str(r,"id");try{s3.removeParts(id);removeTree(incoming(id));if(!"READY".equals(Db.str(r,"status"))&&!assets.existsById(id)){s3.remove(id);removeTree(root.resolve(id));}}catch(IOException|RuntimeException ex){/* retry next minute */}
        }
    }
    private void removeTree(Path dir)throws IOException {if(!dir.normalize().startsWith(root)||dir.equals(root))throw new IOException("无效清理路径");if(Files.exists(dir))try(var walk=Files.walk(dir)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
}
