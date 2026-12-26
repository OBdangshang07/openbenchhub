package io.openbenchhub.submission;

import io.openbenchhub.auth.*;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class SubmissionMetadataController {
    private final SubmissionService submissions;
    private final SubmissionMetadataService metadata;
    private final RequestLimits limits;
    private final AdministrativeAccess administrative;
    private final io.openbenchhub.review.ComparisonExposureService exposures;

    public SubmissionMetadataController(SubmissionService submissions,SubmissionMetadataService metadata,RequestLimits limits,AdministrativeAccess administrative,io.openbenchhub.review.ComparisonExposureService exposures) {
        this.submissions=submissions; this.metadata=metadata; this.limits=limits;
        this.administrative=administrative;
        this.exposures=exposures;
    }

    @PutMapping("/submissions/{id}/model-metadata")
    public SubmissionMetadataService.State update(@AuthenticationPrincipal Actor actor,@PathVariable String id,
        @Valid @RequestBody SubmissionMetadataService.Update input,HttpServletRequest request) {
        if(actor.admin())administrative.require(actor,request);
        limits.check("metadata:"+actor.id(),60);
        return metadata.update(actor,id,input);
    }

    @PostMapping("/me/submissions/model-metadata")
    public List<SubmissionMetadataService.State> batch(@AuthenticationPrincipal Actor actor,
        @Valid @RequestBody SubmissionMetadataService.Batch input,HttpServletRequest request) {
        if(actor.admin())administrative.require(actor,request);
        limits.check("metadata-batch:"+actor.id(),20);
        return metadata.batch(actor,input);
    }

    @GetMapping("/submissions/{id}/model-metadata/history")
    public List<SubmissionMetadataService.History> history(@AuthenticationPrincipal Actor actor,@PathVariable String id) {
        var submission=submissions.readable(id,actor);
        exposures.detailViewed(actor,submission);
        return metadata.history(id,actor);
    }
}
