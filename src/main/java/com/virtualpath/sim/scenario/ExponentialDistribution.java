package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Exponential processing time with the given {@code mean}.
 */
public record ExponentialDistribution(
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double mean) implements Distribution {
}
