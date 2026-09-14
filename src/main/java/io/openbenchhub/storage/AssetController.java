package io.openbenchhub.storage;

import io.openbenchhub.auth.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController @RequestMapping("/api/v1/assets")
public class AssetController {
    private final AssetService service; private final LocalStorage storage; private final RequestLimits limits;
    public AssetController(AssetService service, LocalStorage storage, RequestLimits limits) { this.service = service; this.storage = storage; this.limits = limits; }
    @GetMapping("/mine") public io.openbenchhub.common.PageResult<AssetService.AssetView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.mine(actor,page,size);}
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public AssetService.AssetView upload(@AuthenticationPrincipal Actor actor, @RequestParam String purpose, @RequestPart MultipartFile file) throws IOException {
        limits.check("upload:" + actor.id(), 30); return service.upload(actor, purpose, file);
    }
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable String id, @AuthenticationPrincipal Actor actor) {
        var asset = service.readable(id, actor);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(asset.filename, StandardCharsets.UTF_8).build().toString())
            .header("Content-Security-Policy", "sandbox; default-src 'none'").header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.noStore()).eTag(asset.sha256).body(new FileSystemResource(storage.blob(asset.id)));
    }
}
