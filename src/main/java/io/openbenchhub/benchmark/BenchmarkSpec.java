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
    @NotNull @Valid EvaluationRule evaluation
) {
    public enum Category { FRONTEND, BACKEND, MATH, ALGORITHM, WRITING, RESEARCH }
    public enum Kind { HOSTED, EXTERNAL_INDEX, ADAPTED }
    public enum OutputKind { TEXT, STATIC_SITE, FILES }
    public enum EvaluationMode { HUMAN_PAIRWISE, HUMAN_RUBRIC, NUMERIC_EXACT, MATH_STRUCTURED, HIDDEN_TESTS, HTTP_TESTS }
    public record Output(@NotNull OutputKind kind, @NotNull @Size(max = 40) List<@NotBlank @Size(max = 180) String> requiredFiles) {}
    public record Permissions(boolean network, boolean browser, boolean shell,
        @NotNull @Size(max = 40) List<@NotBlank @Size(max = 253) String> networkAllowList) {}
    public record Limits(@Min(1) @Max(86400) int maxSeconds, @Min(1) @Max(100) int maxAttempts,
                         @Min(1) @Max(10000000) long maxTokens) {}
    public record Criterion(@NotBlank @Pattern(regexp = "[a-z][a-z0-9_]{0,39}") String id,
        @NotBlank @Size(max = 100) String label, @NotBlank @Size(max = 1000) String description,
        @NotNull @DecimalMin("0.01") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight) {}
    public record EvaluationRule(@NotNull EvaluationMode mode,
        @NotNull @Size(max = 20) List<@Valid Criterion> criteria,
        @NotBlank @Size(max = 4000) String instructions) {}
}
