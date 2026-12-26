package io.openbenchhub.storage;

import io.openbenchhub.common.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** Immutable image-set metadata. Public access is always checked by AssetService/ReviewService. */
@Service
public class ImageSets {
    private final Db db; private final Json json;
    public ImageSets(Db db,Json json) {this.db=db;this.json=json;}
    public record Item(String id,String filename,String sha256,long sizeBytes,int width,int height,String mediaType) {}
    public record Manifest(String schema,List<Item> items,List<String> skippedFiles,long originalBytes,String previewPolicy) {}
    public record Info(int imageCount,long originalBytes,String manifestHash,String previewPolicy) {}
    public Info info(String id) {
        var rows=db.jdbc.queryForList("select * from image_sets where asset_id=?",id);
        if(rows.isEmpty())return null;
        var r=rows.getFirst();var m=json.read(Db.str(r,"manifest_json"),Manifest.class);
        return new Info(m.items.size(),m.originalBytes,Db.str(r,"manifest_hash"),m.previewPolicy);
    }
    public Manifest manifest(String id) {
        return json.read(Db.str(db.one("select manifest_json from image_sets where asset_id=?",id),"manifest_json"),Manifest.class);
    }
    public Item item(String id,String item) {
        return manifest(id).items.stream().filter(i->i.id.equals(item)).findFirst().orElseThrow(ApiException::missing);
    }
}
