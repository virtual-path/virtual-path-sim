package com.virtualpath.sim.run;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body of {@code POST /api/v1/comparisons}: at least two distinct run ids; the first
 * run is the baseline for all deltas.
 */
public record ComparisonRequest(
        @NotNull @Size(min = 2, message = "at least two runIds are required")
        List<@NotBlank String> runIds) {
}
