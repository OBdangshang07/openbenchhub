package io.openbenchhub.benchmark;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;

public record BenchmarkSpec(
    @NotBlank @Size(max = 160) String title,
    @NotBlank @Size(max = 2000) String summary,
    @NotNull Category category,
    @NotNull Kind kind,
    @NotNull @Size(max = 50000) String prompt,
    @NotBlank @Size(max = 160) String license,
    @NotBlank @Size(max = 200) String attribution,
    @Size(max = 2000) @Schema(nullable = true) String sourceUrl,
    @Size(max = 200) @Schema(nullable = true) String sourceRevision,
    @NotNull @Size(max = 12) List<@NotBlank @Size(max = 40) String> tags,
    @NotNull @Size(max = 20) List<@NotBlank @Size(max = 36) String> resourceIds,
    @NotNull @Valid Output output,
    @NotNull @Valid Permissions permissions,
    @NotNull @Valid Limits limits,
    @NotNull @Valid EvaluationRule evaluation,
    @Valid @Schema(nullable = true) @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Vision vision
) {
    public BenchmarkSpec(String title,String summary,Category category,Kind kind,String prompt,String license,String attribution,String sourceUrl,String sourceRevision,List<String> tags,List<String> resourceIds,Output output,Permissions permissions,Limits limits,EvaluationRule evaluation) {
        this(title,summary,category,kind,prompt,license,attribution,sourceUrl,sourceRevision,tags,resourceIds,output,permissions,limits,evaluation,null);
    }
    public static final String DEFAULT_INSTRUCTIONS = "按任务要求与评分标准评价作品。";
    public static List<Criterion> defaultCriteria() {
        return List.of(new Criterion("quality", "整体质量", "根据任务要求，综合评价完成度、正确性与表达质量。", new BigDecimal("100")));
    }
    /** Applied before validation on new input. Existing complete frozen definitions serialize unchanged. */
    public BenchmarkSpec {
        summary = summary == null || summary.isBlank() ? (title == null ? "" : title) : summary;
        kind = kind == null ? Kind.HOSTED : kind;
        prompt = prompt == null ? "" : prompt;
        license = license == null || license.isBlank() ? "未注明" : license;
        attribution = attribution == null || attribution.isBlank() ? "未注明" : attribution;
        tags = tags == null ? List.of() : tags;
        resourceIds = resourceIds == null ? List.of() : resourceIds;
        if (category == Category.MULTIMODAL && vision == null) vision = new Vision(VisionTask.IMAGE_UNDERSTANDING, DatasetMode.GROUP);
        boolean code = category == Category.FRONTEND || category == Category.BACKEND || category == Category.ALGORITHM;
        if (output == null) output = new Output(category == Category.FRONTEND ? OutputKind.STATIC_SITE : category == Category.MULTIMODAL && vision.task() != VisionTask.IMAGE_UNDERSTANDING ? OutputKind.IMAGE_SET : code ? OutputKind.FILES : OutputKind.TEXT, null);
        if (permissions == null) permissions = new Permissions(false, category == Category.FRONTEND, code, List.of());
        if (limits == null) limits = new Limits(3600, 1, 100000L);
        if (evaluation == null) evaluation = new EvaluationRule(EvaluationMode.HUMAN_RUBRIC, defaultCriteria(), DEFAULT_INSTRUCTIONS);
    }
    /** Write schema: defaults are optional in requests; normalized BenchmarkSpec responses stay complete. */
    @Schema(description = "Only title, category and a runnable task's prompt need user input. Omitted settings use published, editable defaults; no license is inferred.")
    public record DraftInput(@NotBlank String title, @NotNull Category category, String prompt,
        String summary, Kind kind, String license, String attribution, @Schema(nullable = true) String sourceUrl, @Schema(nullable = true) String sourceRevision,
        List<String> tags, List<String> resourceIds, Output output, Permissions permissions, Limits limits, EvaluationRule evaluation, Vision vision) {}
    public enum Category { FRONTEND, BACKEND, MATH, ALGORITHM, WRITING, RESEARCH, MULTIMODAL }
    public enum Kind { HOSTED, EXTERNAL_INDEX, ADAPTED }
    public enum OutputKind { TEXT, STATIC_SITE, FILES, IMAGE_SET }
    public enum EvaluationMode { HUMAN_PAIRWISE, HUMAN_RUBRIC, NUMERIC_EXACT, MATH_STRUCTURED, HIDDEN_TESTS, HTTP_TESTS, IMAGE_ANSWERS }
    public enum VisionTask { IMAGE_UNDERSTANDING, IMAGE_GENERATION, IMAGE_EDIT }
    public enum DatasetMode { GROUP, PER_IMAGE }
    public record Vision(@NotNull VisionTask task, @NotNull DatasetMode datasetMode) {}
    public record Output(@NotNull OutputKind kind, @NotNull @Size(max = 40) List<@NotBlank @Size(max = 180) String> requiredFiles) {
        public Output { requiredFiles = requiredFiles == null ? kind == OutputKind.STATIC_SITE ? List.of("index.html") : List.of() : requiredFiles; }
    }
    public record Permissions(boolean network, boolean browser, boolean shell,
        @NotNull @Size(max = 40) List<@NotBlank @Size(max = 253) String> networkAllowList) {
        public Permissions { networkAllowList = networkAllowList == null ? List.of() : networkAllowList; }
    }
    public record Limits(@Min(1) @Max(86400) Integer maxSeconds, @Min(1) @Max(100) Integer maxAttempts,
                         @Min(1) @Max(10000000) Long maxTokens) {
        public Limits { maxSeconds = maxSeconds == null ? 3600 : maxSeconds; maxAttempts = maxAttempts == null ? 1 : maxAttempts; maxTokens = maxTokens == null ? 100000L : maxTokens; }
        public Limits(int seconds, int attempts, long tokens) { this(Integer.valueOf(seconds), Integer.valueOf(attempts), Long.valueOf(tokens)); }
    }
    public record Criterion(@NotBlank @Pattern(regexp = "[a-z][a-z0-9_]{0,39}") String id,
        @NotBlank @Size(max = 100) String label, @NotBlank @Size(max = 1000) String description,
        @NotNull @DecimalMin("0.01") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight) {}
    public record EvaluationRule(@NotNull EvaluationMode mode,
        @NotNull @Size(max = 20) List<@Valid Criterion> criteria,
        @NotBlank @Size(max = 4000) String instructions) {
        public EvaluationRule {
            mode = mode == null ? EvaluationMode.HUMAN_RUBRIC : mode;
            criteria = criteria == null ? mode == EvaluationMode.HUMAN_RUBRIC ? defaultCriteria() : List.of() : criteria;
            instructions = instructions == null || instructions.isBlank() ? DEFAULT_INSTRUCTIONS : instructions;
        }
    }
}
