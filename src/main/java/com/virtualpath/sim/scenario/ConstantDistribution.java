package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Deterministic processing time ({@code {"dist": "constant", "value": seconds}}).
 */
public record ConstantDistribution(
        @NotNull @DecimalMin("0.0") Double value) implements Distribution {
}
