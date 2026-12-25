package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Empirical processing time drawn uniformly with replacement from the given {@code samples}.
 */
public record EmpiricalDistribution(
        @NotNull @Size(min = 1) List<@NotNull @DecimalMin("0.0") Double> samples) implements Distribution {

    public EmpiricalDistribution {
        samples = ModelCollections.immutable(samples);
    }
}
