package io.openbenchhub.storage;

import io.openbenchhub.common.ApiException;
import io.openbenchhub.review.ReviewService;
import io.openbenchhub.submission.*;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Reachable only by the separately hosted preview proxy with its deployment secret. */
@RestController @io.swagger.v3.oas.annotations.Hidden
public class PreviewController {
    @org.springframework.beans.factory.annotation.Autowired private ImageSets imageSets;
    private final SubmissionService submissions; private final ReviewService reviews; private final LocalStorage storage;
    private final Assets assets; private final byte[] secret; private final String previewBase;
    public PreviewController(SubmissionService submissions, ReviewService reviews, LocalStorage storage,
        Assets assets, @Value("${app.preview-key}") String secret, @Value("${app.preview-base-url}") String previewBase) {
        this.submissions = submissions; this.reviews = reviews; this.storage = storage; this.assets = assets;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.previewBase=previewBase.replaceAll("/+$","");
    }
    @GetMapping("/internal/preview/{kind}/{id}/{slot}/**")
    public ResponseEntity<Resource> file(@PathVariable String kind, @PathVariable String id, @PathVariable String slot,
        @RequestHeader(value = "X-Preview-Key", defaultValue = "") String key, HttpServletRequest request) {
        if (!MessageDigest.isEqual(secret, key.getBytes(StandardCharsets.UTF_8))) throw ApiException.missing();
        Submission submission;String selected=null;
        if (kind.equals("submissions") && slot.equals("site")) submission = submissions.publicSubmission(id);
        else if (kind.equals("pairs")) submission = reviews.previewSubmission(id, slot);
        else if (kind.equals("drafts") && slot.equals("site")) {var draft=submissions.privatePreview(id);submission=draft.submission();selected=draft.entrypoint();}
        else throw ApiException.missing();
        if(submission.assetId==null)throw ApiException.missing();
        var asset=assets.findById(submission.assetId).orElseThrow();
        String prefix = "/internal/preview/" + kind + "/" + id + "/" + slot + "/";
        String relative = org.springframework.web.util.UriUtils.decode(request.getRequestURI().substring(prefix.length()),StandardCharsets.UTF_8);
        if(imageSets.info(asset.id)!=null){
            if(!relative.matches("images/image-[0-9]{4}(-thumb)?\\.webp"))throw ApiException.missing();
            String item=relative.substring(7,17);imageSets.item(asset.id,item);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/webp")).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer")
                .body(new FileSystemResource(storage.image(asset.id,item,relative.endsWith("-thumb.webp"))));
        }
        if(!asset.staticSite)throw ApiException.missing();
        LocalStorage.validatePath(relative);
        String entrypoint=storage.previewEntrypoint(asset,selected==null?submission.previewEntrypoint:selected);
        String publicPrefix="/"+kind+"/"+id+"/"+slot+"/";
        // Keep each document at its original path: ../ references then resolve correctly.
        if(relative.equals("index.html") && entrypoint!=null && !relative.equals(entrypoint))
            return ResponseEntity.status(HttpStatus.FOUND).location(java.net.URI.create(publicPrefix+org.springframework.web.util.UriUtils.encodePath(entrypoint,StandardCharsets.UTF_8)))
                .cacheControl(CacheControl.noStore()).build();
        if(!StaticPreview.publicFile(relative))throw ApiException.missing();
        Path file = storage.preview(submission.assetId, relative);
        String extension = relative.substring(relative.lastIndexOf('.') + 1).toLowerCase();
        var types = Map.ofEntries(Map.entry("html","text/html;charset=UTF-8"), Map.entry("css","text/css;charset=UTF-8"),
            Map.entry("js","text/javascript;charset=UTF-8"), Map.entry("mjs","text/javascript;charset=UTF-8"),
            Map.entry("svg","image/svg+xml"), Map.entry("png","image/png"), Map.entry("jpg","image/jpeg"),
            Map.entry("jpeg","image/jpeg"), Map.entry("gif","image/gif"), Map.entry("webp","image/webp"),
            Map.entry("avif","image/avif"), Map.entry("ico","image/x-icon"), Map.entry("woff","font/woff"),
            Map.entry("woff2","font/woff2"), Map.entry("ttf","font/ttf"), Map.entry("otf","font/otf"),
            Map.entry("htm","text/html;charset=UTF-8"),Map.entry("json","application/json"),Map.entry("txt","text/plain;charset=UTF-8"),
            Map.entry("wasm","application/wasm"),Map.entry("glb","model/gltf-binary"),Map.entry("gltf","model/gltf+json"),
            Map.entry("mp3","audio/mpeg"),Map.entry("ogg","audio/ogg"),Map.entry("wav","audio/wav"),Map.entry("mp4","video/mp4"),Map.entry("webm","video/webm"));
        Resource body = new FileSystemResource(file);
        if (java.util.Set.of("html", "htm", "css", "js", "mjs").contains(extension)) {
            try {
                String original = java.nio.file.Files.readString(file, StandardCharsets.UTF_8);
                String adapted = PreviewResourcePaths.rebase(original, entrypoint, publicPrefix, name -> storage.contains(asset.id, name));
                if (!adapted.equals(original)) body = new ByteArrayResource(adapted.getBytes(StandardCharsets.UTF_8));
            } catch (java.io.IOException ex) {
                // Non-UTF8 documents still retain their original response bytes.
            }
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(types.getOrDefault(extension, "application/octet-stream")))
            .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", policy(previewBase+publicPrefix))
            .header("X-OBH-Preview-Policy","static-v3")
            .header("Referrer-Policy", "no-referrer").body(body);
    }
    static String policy(String assetPrefix) {
        String libraries="https://cdnjs.cloudflare.com https://cdn.jsdelivr.net https://unpkg.com";
        return "sandbox allow-scripts; default-src 'none'; script-src 'self' 'unsafe-inline' "+libraries
            +"; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com "+libraries
            +"; img-src 'self' data: blob:; font-src 'self' data: https://fonts.gstatic.com "+libraries
            +"; connect-src "+assetPrefix+"; frame-src 'none'; worker-src blob:; object-src 'none'; base-uri 'none'; form-action 'none'";
    }
}
