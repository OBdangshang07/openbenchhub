package io.openbenchhub.submission;

import jakarta.validation.constraints.*;
import io.openbenchhub.benchmark.BenchmarkSpec;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonInclude;

/** All fields are uploader declarations, not cryptographically verified execution evidence. */
public record RunConfig(
    @Size(max = 160) @Schema(nullable = true, description = "Optional declared model. Unknown models can be completed by the uploader on the website.") String model,
    @Size(max = 100) @Schema(nullable = true) String provider,
    @Size(max = 100) @Schema(nullable = true) String harness,
    @Size(max = 100) @Schema(nullable = true) String harnessVersion,
    @Min(1) @Max(10000) @Schema(nullable = true) Integer attempts,
    @Schema(nullable = true) Boolean humanEdited,
    @Schema(nullable = true) Boolean networkUsed,
    @Min(0) @Max(604800) @Schema(nullable = true) Long durationSeconds,
    @Min(0) @Max(100000000) @Schema(nullable = true) Long totalTokens,
    @Size(max = 4000) @Schema(nullable = true) String notes,
    @Size(max = 80) @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(nullable = true, description = "Optional uploader-declared reasoning setting, e.g. low, medium, high, xhigh, max or a provider-specific value. Omission remains unknown.") String reasoningEffort
) {
    public RunConfig {
        reasoningEffort = reasoningEffort == null || reasoningEffort.isBlank() ? null : reasoningEffort.strip();
    }
    /** Preserve legacy Java callers and canonical request hashes when the new declaration is absent. */
    public RunConfig(String model, String provider, String harness, String harnessVersion, Integer attempts,
            Boolean humanEdited, Boolean networkUsed, Long durationSeconds, Long totalTokens, String notes) {
        this(model, provider, harness, harnessVersion, attempts, humanEdited, networkUsed, durationSeconds, totalTokens, notes, null);
    }
    public RunConfig(String model, String provider, String harness, String harnessVersion, int attempts,
            boolean humanEdited, boolean networkUsed, long durationSeconds, long totalTokens, String notes) {
        this(model, provider, harness, harnessVersion, Integer.valueOf(attempts), Boolean.valueOf(humanEdited),
            Boolean.valueOf(networkUsed), Long.valueOf(durationSeconds), Long.valueOf(totalTokens), notes);
    }
    /** Missing telemetry remains unknown; it must not turn into a zero-cost, single-attempt run. */
    public boolean declarationsComplete() {
        return provider != null && !provider.isBlank() && harness != null && !harness.isBlank()
            && harnessVersion != null && !harnessVersion.isBlank() && attempts != null
            && humanEdited != null && networkUsed != null && durationSeconds != null && totalTokens != null;
    }
    public boolean outsideRules(BenchmarkSpec spec) {
        return Boolean.TRUE.equals(humanEdited)
            || attempts != null && attempts > spec.limits().maxAttempts()
            || totalTokens != null && totalTokens > spec.limits().maxTokens()
            || durationSeconds != null && durationSeconds > spec.limits().maxSeconds()
            || Boolean.TRUE.equals(networkUsed) && !spec.permissions().network();
    }
    public boolean comparable(BenchmarkSpec spec) { return declarationsComplete() && !outsideRules(spec); }
}
