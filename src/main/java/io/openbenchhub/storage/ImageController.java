package io.openbenchhub.storage;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class ImageController {
    private final ImageUploadService uploads;private final ImageSets sets;private final AssetService assets;private final LocalStorage storage;private final RequestLimits limits;
    public ImageController(ImageUploadService uploads,ImageSets sets,AssetService assets,LocalStorage storage,RequestLimits limits){this.uploads=uploads;this.sets=sets;this.assets=assets;this.storage=storage;this.limits=limits;}
    @GetMapping("/image-uploads/capabilities") public ImageUploadService.Capabilities capabilities(){return uploads.capabilities();}
    @PostMapping("/image-uploads") @ResponseStatus(HttpStatus.CREATED)
    public ImageUploadService.View create(@AuthenticationPrincipal Actor actor,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody ImageUploadService.Input input){limits.check("image-session:"+actor.id(),20);return uploads.create(actor,key,input);}
    @GetMapping("/image-uploads/{id}") public ImageUploadService.View view(@AuthenticationPrincipal Actor actor,@PathVariable String id){return uploads.view(actor,id);}
    @PutMapping(value="/image-uploads/{id}/files/{file}/parts/{part}",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ImageUploadService.View part(@AuthenticationPrincipal Actor actor,@PathVariable String id,@PathVariable int file,@PathVariable int part,HttpServletRequest request)throws java.io.IOException {limits.check("image-part:"+actor.id(),1200);return uploads.put(actor,id,file,part,request.getInputStream());}
    @PostMapping("/image-uploads/{id}/complete") public ImageUploadService.View complete(@AuthenticationPrincipal Actor actor,@PathVariable String id){return uploads.complete(actor,id);}
    @PostMapping("/image-uploads/{id}/files/{file}/parts/{part}/sign") public S3Mirror.SignedPart sign(@AuthenticationPrincipal Actor actor,@PathVariable String id,@PathVariable int file,@PathVariable int part){limits.check("image-sign:"+actor.id(),1200);return uploads.sign(actor,id,file,part);}
    @PostMapping("/image-uploads/{id}/files/{file}/parts/{part}/confirm") public ImageUploadService.View confirm(@AuthenticationPrincipal Actor actor,@PathVariable String id,@PathVariable int file,@PathVariable int part)throws java.io.IOException {limits.check("image-part:"+actor.id(),1200);return uploads.confirm(actor,id,file,part);}
    @DeleteMapping("/image-uploads/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void cancel(@AuthenticationPrincipal Actor actor,@PathVariable String id){uploads.cancel(actor,id);}
    @GetMapping("/assets/{id}/images") public ImageSets.Manifest manifest(@AuthenticationPrincipal Actor actor,@PathVariable String id){assets.readable(id,actor);return sets.manifest(id);}
    @GetMapping("/assets/{id}/images/{item}/{variant}") public ResponseEntity<Resource> image(@AuthenticationPrincipal Actor actor,@PathVariable String id,@PathVariable String item,@PathVariable String variant){assets.readable(id,actor);var image=sets.item(id,item);java.nio.file.Path path;String type;
        if(variant.equals("original")){path=storage.preview(id,image.filename());type=image.mediaType();}else if(variant.equals("thumb")||variant.equals("display")){path=storage.image(id,item,variant.equals("thumb"));type="image/webp";}else throw ApiException.missing();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").body(new FileSystemResource(path));}
}
