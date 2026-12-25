package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Lognormal processing time; {@code mu} and {@code sigma} parameterise the underlying normal distribution.
 */
public record LognormalDistribution(
        @NotNull Double mu,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double sigma) implements Distribution {
}
