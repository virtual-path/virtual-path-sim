package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Triangular processing time with lower bound {@code min}, {@code mode} and upper bound {@code max}.
 */
public record TriangularDistribution(
        @NotNull @DecimalMin("0.0") Double min,
        @NotNull @DecimalMin("0.0") Double mode,
        @NotNull @DecimalMin("0.0") Double max) implements Distribution {
}
