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
    private final SubmissionService submissions; private final ReviewService reviews; private final LocalStorage storage;
    private final Assets assets; private final byte[] secret;
    public PreviewController(SubmissionService submissions, ReviewService reviews, LocalStorage storage,
        Assets assets, @Value("${app.preview-key}") String secret) {
        this.submissions = submissions; this.reviews = reviews; this.storage = storage; this.assets = assets;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }
    @GetMapping("/internal/preview/{kind}/{id}/{slot}/**")
    public ResponseEntity<Resource> file(@PathVariable String kind, @PathVariable String id, @PathVariable String slot,
        @RequestHeader(value = "X-Preview-Key", defaultValue = "") String key, HttpServletRequest request) {
        if (!MessageDigest.isEqual(secret, key.getBytes(StandardCharsets.UTF_8))) throw ApiException.missing();
        Submission submission;
        if (kind.equals("submissions") && slot.equals("site")) submission = submissions.publicSubmission(id);
        else if (kind.equals("pairs")) submission = reviews.previewSubmission(id, slot);
        else throw ApiException.missing();
        if (submission.assetId == null || !assets.findById(submission.assetId).orElseThrow().staticSite) throw ApiException.missing();
        String prefix = "/internal/preview/" + kind + "/" + id + "/" + slot + "/";
        String relative = request.getRequestURI().substring(prefix.length());
        Path file = storage.preview(submission.assetId, relative);
        String extension = relative.substring(relative.lastIndexOf('.') + 1).toLowerCase();
        var types = Map.ofEntries(Map.entry("html","text/html;charset=UTF-8"), Map.entry("css","text/css;charset=UTF-8"),
            Map.entry("js","text/javascript;charset=UTF-8"), Map.entry("mjs","text/javascript;charset=UTF-8"),
            Map.entry("svg","image/svg+xml"), Map.entry("png","image/png"), Map.entry("jpg","image/jpeg"),
            Map.entry("jpeg","image/jpeg"), Map.entry("gif","image/gif"), Map.entry("webp","image/webp"),
            Map.entry("avif","image/avif"), Map.entry("ico","image/x-icon"), Map.entry("woff","font/woff"),
            Map.entry("woff2","font/woff2"), Map.entry("ttf","font/ttf"), Map.entry("otf","font/otf"));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(types.getOrDefault(extension, "application/octet-stream")))
            .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "sandbox allow-scripts; default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'")
            .header("Referrer-Policy", "no-referrer").body(new FileSystemResource(file));
    }
}
