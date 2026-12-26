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
    private final AssetService service; private final LocalStorage storage; private final RequestLimits limits; private final io.openbenchhub.common.WriteReceipts receipts;
    public AssetController(AssetService service, LocalStorage storage, RequestLimits limits, io.openbenchhub.common.WriteReceipts receipts) { this.service = service; this.storage = storage; this.limits = limits; this.receipts=receipts; }
    @GetMapping("/mine") public io.openbenchhub.common.PageResult<AssetService.AssetView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.mine(actor,page,size);}
    @GetMapping("/usage") public AssetService.Usage usage(@AuthenticationPrincipal Actor actor){return service.usage(actor);}
    @GetMapping("/manage") public io.openbenchhub.common.PageResult<AssetService.ManagedAsset> manage(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){io.openbenchhub.common.Db.offset(page,size);return service.manage(actor,page,size);}
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@AuthenticationPrincipal Actor actor,@PathVariable String id){service.delete(actor,id);}
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    @org.springframework.transaction.annotation.Transactional(rollbackFor=IOException.class)
    public AssetService.AssetView upload(@AuthenticationPrincipal Actor actor, @RequestParam String purpose, @RequestPart MultipartFile file, @RequestHeader(value="Idempotency-Key",required=false) String key, @RequestParam(required=false) String entrypoint) throws IOException {
        limits.check("upload:" + actor.id(), 30);
        actor.requireScope(purpose.equals("RESOURCE") ? "benchmarks:write" : "submissions:write");
        if(file.getSize()>50L*1024*1024)throw new io.openbenchhub.common.ApiException(HttpStatus.PAYLOAD_TOO_LARGE,"UPLOAD_TOO_LARGE","上传文件超过50 MiB。");
        String digest;try(var in=file.getInputStream()){digest=io.openbenchhub.common.Json.hash(in,50L*1024*1024);}
        var receiptBody=new java.util.LinkedHashMap<String,Object>();receiptBody.put("purpose",purpose);receiptBody.put("filename",java.util.Objects.toString(file.getOriginalFilename(),""));receiptBody.put("sha256",digest);
        if(entrypoint!=null&&!entrypoint.isBlank())receiptBody.put("entrypoint",entrypoint);
        String previous=receipts.reserve(actor,"asset",key,receiptBody);
        if(previous!=null) return service.view(service.owned(previous,actor.id(),purpose));
        var result=service.upload(actor,purpose,file,entrypoint);receipts.complete(actor,"asset",key,result.id());return result;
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
