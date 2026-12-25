package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Uniform processing time between {@code min} and {@code max} seconds.
 */
public record UniformDistribution(
        @NotNull @DecimalMin("0.0") Double min,
        @NotNull @DecimalMin("0.0") Double max) implements Distribution {
}
