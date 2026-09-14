package io.openbenchhub.storage;

import io.openbenchhub.common.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Inert storage only. Uploaded files are never executed by this process. */
@Component
public class LocalStorage {
    private final Path root; private final S3Mirror s3;
    private static final long MAX_EXPANDED = 50L * 1024 * 1024;
    private static final Set<String> SITE_EXTENSIONS = Set.of("html","css","js","mjs","json","map","txt","png","jpg","jpeg","gif","webp","svg","ico","woff","woff2","ttf","otf","avif");
    public LocalStorage(@Value("${app.storage-root}") String root, S3Mirror s3) throws IOException {
        this.s3=s3;
        this.root = Path.of(root).toAbsolutePath().normalize(); Files.createDirectories(this.root);
    }
    public record Stored(String sha256, long sizeBytes, boolean staticSite) {}
    public Stored store(String id, String filename, InputStream source, long size) throws IOException {
        Path directory = directory(id); Files.createDirectory(directory);
        try {
            Path blob = directory.resolve("blob");
            try (var output = Files.newOutputStream(blob)) {
                byte[] buffer = new byte[8192]; int n; long total = 0;
                while ((n = source.read(buffer)) != -1) {
                    total += n; if (total > 20L * 1024 * 1024) throw ApiException.bad("Upload exceeds 20 MiB");
                    output.write(buffer, 0, n);
                }
            }
            if (Files.size(blob) == 0) throw ApiException.bad("Empty files are not accepted");
            boolean site = false;
            if (filename.endsWith(".zip")) site = unpack(blob, directory.resolve("expanded"));
            else if (filename.endsWith(".html")) {
                Files.createDirectory(directory.resolve("expanded"));
                Files.copy(blob, directory.resolve("expanded/index.html")); site = true;
            }
            s3.upload(id,directory);
            return new Stored(Json.hash(Files.readAllBytes(blob)), Files.size(blob), site);
        } catch (Exception ex) { remove(id); throw ex; }
    }
    private boolean unpack(Path blob, Path destination) throws IOException {
        Files.createDirectory(destination); long expanded = 0; int entries = 0;
        Set<String> names = new HashSet<>(); List<String> files = new ArrayList<>();
        // ZipFile validates the central directory; symlinks are materialized as inert regular files.
        try (var zip = new ZipFile(blob.toFile())) {
            var all = zip.entries();
            while (all.hasMoreElements()) {
                var entry = all.nextElement();
                if (++entries > 256) throw ApiException.bad("Archive exceeds 256 entries");
                String name = entry.getName();
                if (entry.isDirectory() && name.endsWith("/")) name = name.substring(0, name.length() - 1);
                validatePath(name);
                if (!names.add(name.toLowerCase(Locale.ROOT))) throw ApiException.bad("Duplicate or case-colliding archive path");
                Path target = destination.resolve(name).normalize();
                if (!target.startsWith(destination)) throw ApiException.bad("Unsafe archive path");
                if (entry.isDirectory()) { Files.createDirectories(target); continue; }
                Files.createDirectories(target.getParent()); files.add(name);
                try (var input = zip.getInputStream(entry); var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[8192]; int n;
                    while ((n = input.read(buffer)) != -1) {
                        expanded += n; if (expanded > MAX_EXPANDED) throw ApiException.bad("Expanded archive exceeds 50 MiB");
                        output.write(buffer, 0, n);
                    }
                }
            }
        } catch (ZipException ex) { throw ApiException.bad("Invalid ZIP archive"); }
        catch (FileAlreadyExistsException | NotDirectoryException ex) { throw ApiException.bad("Conflicting archive paths"); }
        boolean site = files.contains("index.html");
        if (site && files.stream().anyMatch(name -> !SITE_EXTENSIONS.contains(extension(name))))
            throw ApiException.bad("Static sites may contain only HTML, CSS, JavaScript and supported local assets");
        return site;
    }
    public void verify(Asset asset) {
        try {
            Path blob = blob(asset.id);
            if (Files.size(blob) != asset.sizeBytes || !Json.hash(Files.readAllBytes(blob)).equals(asset.sha256))
                throw ApiException.conflict("Stored file integrity check failed");
        } catch (IOException ex) { throw ApiException.conflict("Stored file is unavailable"); }
    }
    public boolean contains(String id, String name) {
        validatePath(name); return Files.isRegularFile(directory(id).resolve("expanded").resolve(name)) || s3.contains(id+"/expanded/"+name);
    }
    public Path preview(String id, String name) {
        validatePath(name); Path path = directory(id).resolve("expanded").resolve(name).normalize();
        hydrate(id+"/expanded/"+name,path);
        if (!Files.isRegularFile(path)) throw ApiException.missing(); return path;
    }
    public Path blob(String id) { Path path=directory(id).resolve("blob"); hydrate(id+"/blob",path); return path; }
    private void hydrate(String key,Path path) { if(!Files.isRegularFile(path) && s3.enabled()) try { s3.fetch(key,path); } catch(IOException ex) { throw ApiException.missing(); } }
    private Path directory(String id) {
        if (!id.matches("[0-9a-f-]{36}")) throw ApiException.missing();
        return root.resolve(id);
    }
    public void remove(String id) throws IOException {
        Path target = directory(id);
        if (!target.startsWith(root) || target.equals(root)) throw new IllegalStateException("Invalid storage cleanup target");
        s3.remove(id);
        if (!Files.exists(target)) return;
        try (var paths = Files.walk(target)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
    public static void validatePath(String path) {
        if (path == null || path.length() > 180 || !path.matches("[A-Za-z0-9_][A-Za-z0-9_./-]*") ||
                Arrays.stream(path.split("/", -1)).anyMatch(p -> p.isEmpty() || p.equals(".") || p.equals("..")))
            throw ApiException.bad("Paths must be relative ASCII paths without empty, dot or parent segments");
    }
    private static String extension(String filename) { int i = filename.lastIndexOf('.'); return i < 0 ? "" : filename.substring(i + 1).toLowerCase(Locale.ROOT); }
}
