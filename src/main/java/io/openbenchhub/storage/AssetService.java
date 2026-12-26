package io.openbenchhub.storage;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.ApiException;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AssetService {
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired private ImageSets imageSets;
    private final io.openbenchhub.common.Db db; private final Assets assets; private final LocalStorage storage; private final int maxUserAssets; private final long maxBytes;
    public AssetService(Assets assets, LocalStorage storage, io.openbenchhub.common.Db db, @Value("${app.max-user-assets}") int maxUserAssets,@Value("${app.max-user-storage-bytes:1073741824}") long maxBytes) {
        this.db=db; this.assets = assets; this.storage = storage; this.maxUserAssets = maxUserAssets;this.maxBytes=maxBytes;
    }
    public record AssetView(String id, String filename, String mediaType, String sha256, long sizeBytes, String purpose, boolean staticSite, StaticPreview.Info preview,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) ImageSets.Info imageSet) {}
    @Transactional
    public AssetView upload(Actor actor, String purpose, MultipartFile file) throws IOException { return upload(actor,purpose,file,null); }
    @Transactional
    public AssetView upload(Actor actor, String purpose, MultipartFile file, String entrypoint) throws IOException {
        if (!Set.of("RESOURCE", "SUBMISSION").contains(purpose)) throw ApiException.bad("Purpose must be RESOURCE or SUBMISSION");
        actor.requireScope(purpose.equals("RESOURCE") ? "benchmarks:write" : "submissions:write");
        policy.active(actor);
        if (assets.countByOwnerId(actor.id()) + db.jdbc.queryForObject("select count(*) from image_uploads where owner_id=? and status in ('UPLOADING','QUEUED','PROCESSING')",Long.class,actor.id()) >= maxUserAssets) throw ApiException.conflict("Account storage quota reached");
        String filename = java.text.Normalizer.normalize(Optional.ofNullable(file.getOriginalFilename()).orElse(""),java.text.Normalizer.Form.NFC).strip();
        if(filename.isEmpty()||filename.length()>160||filename.startsWith(".")||filename.endsWith(".")||filename.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||"/\\\\:<>\"|?*".indexOf(c)>=0))throw ApiException.bad("文件名最多160字符，不能包含路径、控制符或特殊路径字符。");
        if(filename.split("\\.",2)[0].toUpperCase(Locale.ROOT).matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"))throw ApiException.bad("请避免使用操作系统保留文件名。");
        var types = Map.ofEntries(Map.entry("zip", "application/zip"), Map.entry("html", "text/html"), Map.entry("htm", "text/html"),
            Map.entry("txt", "text/plain"), Map.entry("md", "text/markdown"), Map.entry("json", "application/json"),
            Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("pdf", "application/pdf"), Map.entry("csv", "text/csv"));
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!types.containsKey(extension)) throw ApiException.bad("Unsupported upload type; put source files in a ZIP archive");
        long used=usedBytes(actor.id());
        if(file.getSize()>maxBytes-used)throw ApiException.conflict("账户存储空间不足。");
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.UPLOAD_FILES,1);
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.UPLOAD_BYTES,Math.max(1,file.getSize()));
        // Keep admission atomic with other accounts and pending image-set capacity reservations.
        db.one("select id from image_storage_guard where id=1 for update");
        long reserved=db.jdbc.queryForObject("select coalesce(sum(reserved_bytes),0) from image_uploads where status in ('UPLOADING','QUEUED','PROCESSING')",Long.class);
        storage.requireUploadCapacity(file.getSize(),filename,reserved);
        var asset = new Asset(); asset.ownerId = actor.id(); asset.filename = filename; asset.purpose = purpose; asset.mediaType = types.get(extension);
        LocalStorage.Stored stored;
        try (var stream = file.getInputStream()) { stored = storage.store(asset.id, filename, stream, file.getSize(),entrypoint); }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) try { storage.remove(asset.id); } catch (IOException ex) { /* Unreferenced private orphan; never made public. */ }
            }
        });
        asset.sha256 = stored.sha256(); asset.sizeBytes = stored.sizeBytes(); asset.staticSite = stored.staticSite();
        asset.storageBytes=storage.storageBytes(asset.id,filename,asset.sizeBytes);
        if(asset.storageBytes>maxBytes-used)throw ApiException.conflict("账户存储空间不足（包括解压后的文件）。");
        assets.saveAndFlush(asset); return view(asset);
    }
    public io.openbenchhub.common.PageResult<AssetView> mine(Actor actor,int page,int size) {io.openbenchhub.common.Db.offset(page,size);return io.openbenchhub.common.PageResult.of(assets.findByOwnerId(actor.id(),org.springframework.data.domain.PageRequest.of(page,size,org.springframework.data.domain.Sort.by("createdAt","id").descending())).map(this::view));}
    public Asset owned(String id, String owner, String purpose) {
        if(TransactionSynchronizationManager.isActualTransactionActive()&&!TransactionSynchronizationManager.isCurrentTransactionReadOnly())db.one("select id from assets where id=? for update",id);
        Asset asset = assets.findById(id).orElseThrow(ApiException::missing);
        if (!asset.ownerId.equals(owner) || !asset.purpose.equals(purpose)) throw ApiException.forbidden();
        storage.verify(asset); return asset;
    }
    public Asset readable(String id, Actor actor) {
        var asset = assets.findById(id).orElseThrow(ApiException::missing);
        if (actor != null && (actor.admin() || actor.id().equals(asset.ownerId))) return asset;
        if (assets.publicResourceReferences(id) == 0 && assets.publicSubmissionReferences(id) == 0) throw ApiException.missing();
        return asset;
    }
    public AssetView view(Asset asset) { return new AssetView(asset.id, asset.filename, asset.mediaType, asset.sha256, asset.sizeBytes, asset.purpose, asset.staticSite,storage.previewInfo(asset),imageSets.info(asset.id)); }
    public record Usage(long usedBytes,long limitBytes,long assetCount,long limitCount) {}
    public record ManagedAsset(String id,String filename,long sizeBytes,long storageBytes,String purpose,java.time.Instant createdAt,boolean referenced,boolean deletable) {}
    private long usedBytes(String owner) {
        for(var row:db.jdbc.queryForList("select id,filename,size_bytes from assets where owner_id=? and storage_bytes is null",owner))db.jdbc.update("update assets set storage_bytes=? where id=? and storage_bytes is null",storage.storageBytes(io.openbenchhub.common.Db.str(row,"id"),io.openbenchhub.common.Db.str(row,"filename"),((Number)row.get("size_bytes")).longValue()),row.get("id"));
        return db.jdbc.queryForObject("select coalesce(sum(storage_bytes),0) from assets where owner_id=?",Long.class,owner)
            +db.jdbc.queryForObject("select coalesce(sum(reserved_bytes),0) from image_uploads where owner_id=? and status in ('UPLOADING','QUEUED','PROCESSING')",Long.class,owner);
    }
    @Transactional public Usage usage(Actor actor) {policy.active(actor);return new Usage(usedBytes(actor.id()),maxBytes,assets.countByOwnerId(actor.id()),maxUserAssets);}
    private boolean referenced(String id) {
        return db.jdbc.queryForObject("select exists(select 1 from submissions where asset_id=?) or exists(select 1 from benchmark_versions where json_contains(json_extract(spec_json,'$.resourceIds'),json_quote(?)))",Boolean.class,id,id);
    }
    @Transactional public io.openbenchhub.common.PageResult<ManagedAsset> manage(Actor actor,int page,int size) {
        usage(actor);return io.openbenchhub.common.PageResult.of(assets.findByOwnerId(actor.id(),org.springframework.data.domain.PageRequest.of(page,size,org.springframework.data.domain.Sort.by("createdAt","id").descending())).map(a->{boolean ref=referenced(a.id);return new ManagedAsset(a.id,a.filename,a.sizeBytes,a.storageBytes,a.purpose,a.createdAt,ref,!ref&&a.createdAt.isBefore(java.time.Instant.now().minusSeconds(3600)));}));
    }
    @Transactional public void delete(Actor actor,String id) {
        policy.active(actor);
        var row=db.one("select owner_id,created_at from assets where id=? for update",id);
        if(!actor.id().equals(row.get("owner_id")))throw ApiException.missing();
        if(referenced(id)||!io.openbenchhub.common.Db.instant(row,"created_at").isBefore(java.time.Instant.now().minusSeconds(3600)))throw ApiException.conflict("只能删除上传超过1小时、未被任何作品或基准引用的文件。");
        db.jdbc.update("insert into asset_cleanup values (?,?)",id,io.openbenchhub.common.Db.now());
        db.jdbc.update("delete from assets where id=?",id);
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000,initialDelay=60000) public void cleanupDeleted() {
        db.jdbc.update("delete from draft_preview_sessions where expires_at < UTC_TIMESTAMP(6)");
        for(String id:db.jdbc.queryForList("select asset_id from asset_cleanup order by created_at limit 50",String.class)) {
            if(assets.existsById(id))continue;
            try{storage.remove(id);db.jdbc.update("delete from asset_cleanup where asset_id=?",id);}catch(IOException|RuntimeException ex){org.slf4j.LoggerFactory.getLogger(AssetService.class).warn("Asset cleanup will retry: {}",id);}
        }
    }
    /** Called only after an owned draft has detached its asset, inside the same transaction. */
    public void discardDetached(String id,String owner) {
        var row=db.one("select owner_id from assets where id=? for update",id);
        if(!owner.equals(row.get("owner_id")) || referenced(id))return;
        db.jdbc.update("insert into asset_cleanup values (?,?)",id,io.openbenchhub.common.Db.now());
        db.jdbc.update("delete from assets where id=?",id);
    }
}
