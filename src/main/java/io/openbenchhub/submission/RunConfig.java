package io.openbenchhub.submission;

import jakarta.validation.constraints.*;

/** All fields are uploader declarations, not cryptographically verified execution evidence. */
public record RunConfig(
    @NotBlank @Size(max = 160) String model,
    @NotBlank @Size(max = 100) String provider,
    @NotBlank @Size(max = 100) String harness,
    @NotBlank @Size(max = 100) String harnessVersion,
    @Min(1) @Max(10000) int attempts,
    boolean humanEdited,
    boolean networkUsed,
    @Min(0) @Max(604800) long durationSeconds,
    @Min(0) @Max(100000000) long totalTokens,
    @NotNull @Size(max = 4000) String notes
) {}
