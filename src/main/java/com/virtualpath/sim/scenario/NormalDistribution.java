package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Normal processing time with optional lower ({@code min}) and upper ({@code max}) truncation bounds.
 */
public record NormalDistribution(
        @NotNull @DecimalMin("0.0") Double mean,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double stdDev,
        @DecimalMin("0.0") Double min,
        @DecimalMin("0.0") Double max) implements Distribution {
}
