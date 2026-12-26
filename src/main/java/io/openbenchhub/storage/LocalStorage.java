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
    private final Path root; private final S3Mirror s3; private final long minFreeBytes;
    private static final long MAX_EXPANDED = 50L * 1024 * 1024;
    private static final long MAX_UPLOAD = 50L * 1024 * 1024;
    private static final com.fasterxml.jackson.databind.ObjectMapper PREVIEW_JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private static final String PREVIEW_INFO = "preview-v1.json";
    public LocalStorage(String root, S3Mirror s3) throws IOException { this(root,s3,1024L*1024*1024); }
    @org.springframework.beans.factory.annotation.Autowired
    public LocalStorage(@Value("${app.storage-root}") String root, S3Mirror s3,
            @Value("${app.storage-min-free-bytes:1073741824}") long minFreeBytes) throws IOException {
        if(minFreeBytes<0)throw new IllegalArgumentException("Storage reserve must not be negative");
        this.s3=s3;this.minFreeBytes=minFreeBytes;
        this.root = Path.of(root).toAbsolutePath().normalize(); Files.createDirectories(this.root);
    }
    /** Caller serializes admission with image_storage_guard, shared by ordinary and image uploads. */
    public void requireUploadCapacity(long size,String filename,long reservedBytes)throws IOException {
        if(size<0||reservedBytes<0)throw ApiException.bad("Invalid upload size");
        long copy=extension(filename).equals("zip")?MAX_EXPANDED:Set.of("html","htm").contains(extension(filename))?size:0;
        long required=Math.addExact(Math.addExact(size,copy),1024L*1024);
        long free=Files.getFileStore(root).getUsableSpace();
        if(free<minFreeBytes||reservedBytes>free-minFreeBytes||required>free-minFreeBytes-reservedBytes)
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_CAPACITY_LOW","服务器可用存储空间不足，请稍后重试。");
    }
    public record Stored(String sha256, long sizeBytes, boolean staticSite) {}
    public Stored store(String id, String filename, InputStream source, long size) throws IOException {
        return store(id,filename,source,size,null);
    }
    public Stored store(String id, String filename, InputStream source, long size, String entrypoint) throws IOException {
        requireUploadCapacity(size,filename,0);
        Path directory = directory(id); Files.createDirectory(directory);
        try {
            Path blob = directory.resolve("blob");
            try (var output = Files.newOutputStream(blob)) {
                byte[] buffer = new byte[8192]; int n; long total = 0;
                while ((n = source.read(buffer)) != -1) {
                    total += n; if (total > MAX_UPLOAD) throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,"UPLOAD_TOO_LARGE","Upload exceeds 50 MiB");
                    output.write(buffer, 0, n);
                }
            }
            if (Files.size(blob) == 0) throw ApiException.bad("Empty files are not accepted");
            boolean site = false;
            if (extension(filename).equals("zip")) site = unpack(blob, directory.resolve("expanded"),entrypoint);
            else if (Set.of("html","htm").contains(extension(filename))) {
                Files.createDirectory(directory.resolve("expanded"));
                Files.copy(blob, directory.resolve("expanded/index.html")); site = true;
                var info=StaticPreview.inspect(directory.resolve("expanded"),List.of("index.html"),entrypoint);
                Files.writeString(directory.resolve(PREVIEW_INFO),PREVIEW_JSON.writeValueAsString(info),StandardOpenOption.CREATE_NEW);
                site=info.status().equals("READY");
            }
            s3.upload(id,directory);
            return new Stored(Json.hash(blob), Files.size(blob), site);
        } catch (Exception ex) { remove(id); throw ex; }
    }
    private boolean unpack(Path blob, Path destination, String entrypoint) throws IOException {
        Files.createDirectory(destination); long expanded = 0; int entries = 0;
        long ratioLimit=Files.size(blob)*200;
        Set<String> names = new HashSet<>(); List<String> files = new ArrayList<>();
        // ZipFile validates the central directory; symlinks are materialized as inert regular files.
        try (var zip = new ZipFile(blob.toFile())) {
            // Reject a large compression bomb before allocating its expanded representation.
            long declared=0;var sizes=zip.entries();
            while(sizes.hasMoreElements()) {
                var entry=sizes.nextElement();if(entry.isDirectory())continue;
                if(entry.getSize()<0||entry.getSize()>MAX_EXPANDED-declared)throw ApiException.bad("Expanded archive exceeds 50 MiB");
                declared+=entry.getSize();
                if(declared>10L*1024*1024&&declared>ratioLimit)
                    throw ApiException.bad("压缩包展开比例异常且超过10 MiB，请移除重复填充内容后重试。");
            }
            var all = zip.entries();
            while (all.hasMoreElements()) {
                var entry = all.nextElement();
                if (++entries > 256) throw ApiException.bad("Archive exceeds 256 entries");
                String name = entry.getName();
                if (entry.isDirectory() && name.endsWith("/")) name = name.substring(0, name.length() - 1);
                validatePath(name);
                if (!names.add(java.text.Normalizer.normalize(name,java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT))) throw ApiException.bad("Duplicate or case-colliding archive path");
                Path target = destination.resolve(name).normalize();
                if (!target.startsWith(destination)) throw ApiException.bad("Unsafe archive path");
                if (entry.isDirectory()) { Files.createDirectories(target); continue; }
                Files.createDirectories(target.getParent()); files.add(name);
                try (var input = zip.getInputStream(entry); var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[8192]; int n;long actualSize=0;var crc=new CRC32();
                    while ((n = input.read(buffer)) != -1) {
                        expanded += n; if (expanded > MAX_EXPANDED) throw ApiException.bad("Expanded archive exceeds 50 MiB");
                        if(expanded>10L*1024*1024&&expanded>ratioLimit)throw ApiException.bad("压缩包展开比例异常且超过10 MiB，请移除重复填充内容后重试。");
                        actualSize+=n;crc.update(buffer,0,n);
                        output.write(buffer, 0, n);
                    }
                    if(actualSize!=entry.getSize()||crc.getValue()!=entry.getCrc())throw ApiException.bad("Invalid ZIP archive");
                }
            }
        } catch (ZipException ex) { throw ApiException.bad("Invalid ZIP archive"); }
        catch (FileAlreadyExistsException | NotDirectoryException ex) { throw ApiException.bad("Conflicting archive paths"); }
        var info=StaticPreview.inspect(destination,files,entrypoint);
        Files.writeString(destination.getParent().resolve(PREVIEW_INFO),PREVIEW_JSON.writeValueAsString(info),StandardOpenOption.CREATE_NEW);
        return info.status().equals("READY");
    }
    public StaticPreview.Info previewInfo(Asset asset) {
        Path file=directory(asset.id).resolve(PREVIEW_INFO);
        if(!Files.isRegularFile(file) && s3.enabled() && s3.contains(asset.id+"/"+PREVIEW_INFO))hydrate(asset.id+"/"+PREVIEW_INFO,file);
        if(Files.isRegularFile(file))try{return PREVIEW_JSON.readValue(Files.readString(file),StaticPreview.Info.class);}catch(IOException ex){throw ApiException.conflict("无法读取网页识别结果，请联系管理员。");}
        // Legacy sealed assets retain their original entry and hashes.
        return asset.staticSite ? new StaticPreview.Info("READY","index.html","已识别网页入口，原始文件完整保留。",List.of("index.html"))
            : new StaticPreview.Info("NO_ENTRY",null,"文件已保存，未识别到网页入口。",List.of());
    }
    public boolean containsPreview(Asset asset,String required) {
        return containsPreview(asset,required,null);
    }
    public String previewEntrypoint(Asset asset,String selected) {
        var info=previewInfo(asset);
        if(selected==null)return info.entrypoint();
        validatePath(selected);
        if(!asset.staticSite || !info.candidates().contains(selected) || !contains(asset.id,selected))
            throw ApiException.bad("请选择可运行的网页入口。");
        return selected;
    }
    public boolean containsPreview(Asset asset,String required,String selected) {
        String entry=previewEntrypoint(asset,selected);
        if(entry==null)return false;
        if(required.equals("index.html"))return contains(asset.id,entry);
        String parent=entry.contains("/")?entry.substring(0,entry.lastIndexOf('/')+1):"";
        return contains(asset.id,parent+required);
    }
    public void verify(Asset asset) {
        try {
            Path blob = blob(asset.id);
            if (Files.size(blob) != asset.sizeBytes || !Json.hash(blob).equals(asset.sha256))
                throw ApiException.conflict("Stored file integrity check failed");
        } catch (IOException ex) { throw ApiException.conflict("Stored file is unavailable"); }
    }
    /** Logical bytes include the original and its expanded representation, even if mirrored remotely. */
    public long storageBytes(String id,String filename,long original) {
        if(Set.of("html","htm").contains(extension(filename)))return Math.multiplyExact(original,2);
        if(!extension(filename).equals("zip"))return original;
        try(var zip=new ZipFile(blob(id).toFile())) {
            long expanded=0;var entries=zip.entries();
            while(entries.hasMoreElements()){var e=entries.nextElement();if(!e.isDirectory()){if(e.getSize()<0)throw new IOException("Unknown entry size");expanded=Math.addExact(expanded,e.getSize());}}
            if(expanded>MAX_EXPANDED)throw new IOException("Invalid expanded size");return original+expanded;
        }catch(IOException ex){throw ApiException.conflict("无法核实存储用量，请联系管理员。");}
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
    public Path image(String id,String item,boolean thumb) {
        if(!item.matches("image-[0-9]{4}"))throw ApiException.missing();
        String name=item+(thumb?"-thumb":"")+".webp";Path path=directory(id).resolve("images").resolve(name);
        hydrate(id+"/images/"+name,path);if(!Files.isRegularFile(path))throw ApiException.missing();return path;
    }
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
        if (path == null || path.isBlank() || path.length() > 180 || path.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||"\\:<>\"|?*%".indexOf(c)>=0) ||
                Arrays.stream(path.split("/", -1)).anyMatch(p -> p.isBlank() || p.equals(".") || p.equals("..") || p.endsWith(".") || p.endsWith(" ") || p.split("\\.",2)[0].toUpperCase(Locale.ROOT).matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")))
            throw ApiException.bad("文件路径不安全：请移除绝对路径、../、反斜杠、控制字符或特殊路径字符；中文和普通空格可以使用。");
    }
    private static String extension(String filename) { int i = filename.lastIndexOf('.'); return i < 0 ? "" : filename.substring(i + 1).toLowerCase(Locale.ROOT); }
}
