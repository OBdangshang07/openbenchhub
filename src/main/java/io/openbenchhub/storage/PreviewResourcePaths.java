package io.openbenchhub.storage;

import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.web.util.UriUtils;

/** Rebase existing root-relative artifact files for a preview response, never the sealed source. */
final class PreviewResourcePaths {
    private PreviewResourcePaths() {}
    private static final Pattern QUOTED = Pattern.compile("([\"'])(/(?!/)[^\\x00-\\x20\"'<>\\\\]*)(\\1)");
    private static final Pattern CSS_URL = Pattern.compile("(?i)(url\\(\\s*)(/(?!/)[^\\x00-\\x20\"'<>\\\\)]*)(\\s*\\))");

    static String rebase(String content, String entrypoint, String publicPrefix, Predicate<String> exists) {
        String root = entrypoint != null && entrypoint.contains("/")
            ? entrypoint.substring(0, entrypoint.lastIndexOf('/') + 1) : "";
        String quoted = replace(QUOTED, content, root, publicPrefix, exists);
        return replace(CSS_URL, quoted, root, publicPrefix, exists);
    }
    private static String replace(Pattern pattern, String content, String root, String prefix, Predicate<String> exists) {
        var matcher = pattern.matcher(content);
        return matcher.replaceAll(match -> java.util.regex.Matcher.quoteReplacement(match.group(1)
            + local(match.group(2), root, prefix, exists) + match.group(3)));
    }
    private static String local(String url, String root, String prefix, Predicate<String> exists) {
        int end = url.length();
        for (char separator : new char[]{'?', '#'}) { int i = url.indexOf(separator); if (i >= 0) end = Math.min(end, i); }
        String path;
        try {
            path = UriUtils.decode(url.substring(1, end), StandardCharsets.UTF_8);
            LocalStorage.validatePath(path);
            if (!StaticPreview.publicFile(path)) return url;
        } catch (IllegalArgumentException | io.openbenchhub.common.ApiException ex) { return url; }
        String candidate = root + path;
        if (!existing(candidate, exists)) {
            if (root.isEmpty() || !existing(path, exists)) return url;
            candidate = path;
        }
        String encoded = UriUtils.encodePath(candidate, StandardCharsets.UTF_8).replace("'", "%27").replace("&", "%26");
        return prefix + encoded + url.substring(end);
    }
    private static boolean existing(String path, Predicate<String> exists) {
        try { LocalStorage.validatePath(path); }
        catch (io.openbenchhub.common.ApiException ex) { return false; }
        return StaticPreview.publicFile(path) && exists.test(path);
    }
}
