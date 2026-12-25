package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Simulation settings: horizon (s), optional warm-up (s, default 0), non-empty RNG
 * seeds and event log detail (default {@code standard}).
 */
public record SimulationSettings(
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double horizon,
        @DecimalMin("0.0") Double warmup,
        @NotNull @Size(min = 1) List<@NotNull @Min(0) Integer> seeds,
        SimulationDetail detail) {

    public SimulationSettings {
        warmup = warmup == null ? 0.0 : warmup;
        detail = detail == null ? SimulationDetail.standard : detail;
        seeds = ModelCollections.immutable(seeds);
    }
}
