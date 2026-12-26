package io.openbenchhub.benchmark;

import io.openbenchhub.auth.Actor;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/versions/{id}")
public class VisionController {
    private final VisionService vision;
    public VisionController(VisionService vision){this.vision=vision;}
    @GetMapping("/images") public VisionService.Definition images(@AuthenticationPrincipal Actor actor,@PathVariable String id){return vision.detail(actor,id);}
    @GetMapping("/image-key") public VisionService.Key key(@AuthenticationPrincipal Actor actor,@PathVariable String id){return vision.key(actor,id);}
    @PutMapping("/image-key") @ResponseStatus(HttpStatus.NO_CONTENT) public void key(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody VisionService.Key key){vision.key(actor,id,key);}
}
