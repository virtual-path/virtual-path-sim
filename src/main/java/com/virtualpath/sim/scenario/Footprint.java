package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Footprint of a station on the X/Z plane: {@code size = [width(X), depth(Z)]} before
 * {@code rotY} is applied, plus the required free {@code clearance} around it (default 0 mm).
 */
public record Footprint(
        @NotNull @Size(min = 2, max = 2) List<@NotNull @Positive Double> size,
        @DecimalMin("0.0") Double clearance) {

    public Footprint {
        size = ModelCollections.immutable(size);
        clearance = clearance == null ? 0.0 : clearance;
    }
}
