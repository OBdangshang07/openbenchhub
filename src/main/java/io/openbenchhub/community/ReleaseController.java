package io.openbenchhub.community;

import io.openbenchhub.common.PageResult;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/releases")
public class ReleaseController {
    private final ReleaseService service;
    public ReleaseController(ReleaseService service){this.service=service;}
    @GetMapping public PageResult<ReleaseService.Release> list(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return service.list(page,size);}
    @GetMapping("/{version}") public ReleaseService.Release detail(@PathVariable String version){return service.detail(version);}
}
