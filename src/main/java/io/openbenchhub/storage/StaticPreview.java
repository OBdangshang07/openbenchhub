package io.openbenchhub.storage;

import io.openbenchhub.common.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Inspects inert files only; never installs dependencies or executes a build. */
public final class StaticPreview {
    private StaticPreview() {}
    public record Info(String status, @Schema(nullable=true) String entrypoint, String message, List<String> candidates) {}
    private static final Set<String> EXTENSIONS = Set.of("html","htm","css","js","mjs","json","map","txt","png","jpg","jpeg","gif","webp","svg","ico","woff","woff2","ttf","otf","avif","wasm","glb","gltf","bin","mp3","ogg","wav","mp4","webm");
    private static final Set<String> PRIVATE_DIRS = Set.of("node_modules","__macosx");
    private static final Pattern SOURCE_SCRIPT = Pattern.compile("(?is)<script\\b[^>]*\\bsrc\\s*=\\s*[\"'][^\"']*\\.(?:tsx?|jsx|vue|svelte)(?:[?][^\"']*)?[\"']");
    public static boolean publicFile(String name) {
        return Arrays.stream(name.split("/")).noneMatch(p -> p.startsWith(".") || PRIVATE_DIRS.contains(p.toLowerCase(Locale.ROOT))) && EXTENSIONS.contains(extension(name));
    }
    public static String extension(String name) { int i=name.lastIndexOf('.');return i<0?"":name.substring(i+1).toLowerCase(Locale.ROOT); }
    public static Info inspect(Path root, List<String> files, String requested) throws IOException {
        List<String> html=files.stream().filter(StaticPreview::publicFile).filter(n->Set.of("html","htm").contains(extension(n))).sorted().toList();
        List<String> runnable=new ArrayList<>();
        for(String name:html) {
            // Read only the document, not executable JavaScript. Bound inspection to 1 MiB.
            String content;
            try(var input=Files.newInputStream(root.resolve(name))) { content=new String(input.readNBytes(1024*1024),java.nio.charset.StandardCharsets.UTF_8); }
            if(!SOURCE_SCRIPT.matcher(content).find())runnable.add(name);
        }
        if(requested!=null && !requested.isBlank()) {
            LocalStorage.validatePath(requested);
            if(!runnable.contains(requested))throw ApiException.bad("所选网页入口不存在，或仍需先构建为网页。请选择检测到的网页入口。");
            return ready(requested,runnable);
        }
        if(runnable.isEmpty())return new Info(html.isEmpty()?"NO_ENTRY":"NEEDS_BUILD",null,
            html.isEmpty()?"原文件已保存，但没有找到可预览的 HTML。纯源码工程还需提供构建后的网页文件。":"检测到需要编译的网页源码。原文件已保存；请让生成作品的 Agent 将构建结果放入 dist、build 或 docs 后上传。",html);
        // Prefer a compiled output directory, then an index at the project root,
        // then a unique other index/HTML. A wrapping project folder is harmless.
        List<String> best=new ArrayList<>();int bestRank=Integer.MAX_VALUE;
        String wrapper=commonWrapper(files);
        for(String name:runnable) {
            String relative=name.startsWith(wrapper)?name.substring(wrapper.length()):name;
            int rank=rank(relative);
            if(rank<bestRank){bestRank=rank;best.clear();}
            if(rank==bestRank)best.add(name);
        }
        if(best.size()==1)return ready(best.getFirst(),runnable);
        return new Info("CHOOSE_ENTRY",null,"检测到多个网页入口，请选择要展示的页面；无需重新整理压缩包。",runnable);
    }
    private static Info ready(String entry,List<String> candidates) {return new Info("READY",entry,"已识别网页入口，原始文件完整保留。",List.copyOf(candidates));}
    private static String commonWrapper(List<String> files) {
        List<String> relevant=files.stream().filter(n->!n.startsWith("__MACOSX/")).toList();
        String prefix="";
        while(!relevant.isEmpty()) {
            String first=relevant.getFirst();int slash=first.indexOf('/',prefix.length());
            if(slash<0)break;
            String next=first.substring(0,slash+1);
            if(relevant.stream().anyMatch(n->!n.startsWith(next)))break;
            prefix=next;
        }
        return prefix;
    }
    private static int rank(String relative) {
        if(relative.matches("(?:dist|build|docs|out|public)/index\\.html?"))return 0;
        if(relative.matches("index\\.html?"))return 1;
        if(relative.endsWith("/index.html")||relative.endsWith("/index.htm"))return 2;
        return 3;
    }
}
