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
    private final io.openbenchhub.common.Db db; private final Assets assets; private final LocalStorage storage; private final int maxUserAssets;
    public AssetService(Assets assets, LocalStorage storage, io.openbenchhub.common.Db db, @Value("${app.max-user-assets}") int maxUserAssets) {
        this.db=db; this.assets = assets; this.storage = storage; this.maxUserAssets = maxUserAssets;
    }
    public record AssetView(String id, String filename, String mediaType, String sha256, long sizeBytes, String purpose, boolean staticSite) {}
    @Transactional
    public AssetView upload(Actor actor, String purpose, MultipartFile file) throws IOException {
        if (!Set.of("RESOURCE", "SUBMISSION").contains(purpose)) throw ApiException.bad("Purpose must be RESOURCE or SUBMISSION");
        db.one("select id from user_accounts where id=? for update",actor.id());
        if (assets.countByOwnerId(actor.id()) >= maxUserAssets) throw ApiException.conflict("Account storage quota reached");
        String filename = Optional.ofNullable(file.getOriginalFilename()).orElse("").toLowerCase(Locale.ROOT);
        if (!filename.matches("[a-z0-9_][a-z0-9_.-]{0,159}")) throw ApiException.bad("Use an ASCII filename without directory components");
        var types = Map.ofEntries(Map.entry("zip", "application/zip"), Map.entry("html", "text/html"),
            Map.entry("txt", "text/plain"), Map.entry("md", "text/markdown"), Map.entry("json", "application/json"),
            Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("pdf", "application/pdf"), Map.entry("csv", "text/csv"));
        String extension = filename.substring(filename.lastIndexOf('.') + 1);
        if (!types.containsKey(extension)) throw ApiException.bad("Unsupported upload type; put source files in a ZIP archive");
        var asset = new Asset(); asset.ownerId = actor.id(); asset.filename = filename; asset.purpose = purpose; asset.mediaType = types.get(extension);
        LocalStorage.Stored stored;
        try (var stream = file.getInputStream()) { stored = storage.store(asset.id, filename, stream, file.getSize()); }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) try { storage.remove(asset.id); } catch (IOException ex) { /* Unreferenced private orphan; never made public. */ }
            }
        });
        asset.sha256 = stored.sha256(); asset.sizeBytes = stored.sizeBytes(); asset.staticSite = stored.staticSite();
        assets.saveAndFlush(asset); return view(asset);
    }
    public io.openbenchhub.common.PageResult<AssetView> mine(Actor actor,int page,int size) {io.openbenchhub.common.Db.offset(page,size);return io.openbenchhub.common.PageResult.of(assets.findByOwnerId(actor.id(),org.springframework.data.domain.PageRequest.of(page,size,org.springframework.data.domain.Sort.by("createdAt").descending())).map(this::view));}
    public Asset owned(String id, String owner, String purpose) {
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
    public AssetView view(Asset asset) { return new AssetView(asset.id, asset.filename, asset.mediaType, asset.sha256, asset.sizeBytes, asset.purpose, asset.staticSite); }
}
