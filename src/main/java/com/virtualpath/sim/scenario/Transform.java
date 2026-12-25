package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Station placement in millimetres: {@code pos = [x, y, z]} with Y up, {@code rotY} in degrees
 * around +Y (default 0) and uniform {@code scale} (default 1).
 */
public record Transform(
        @NotNull @Size(min = 3, max = 3) List<@NotNull Double> pos,
        Double rotY,
        @Positive Double scale) {

    public Transform {
        pos = ModelCollections.immutable(pos);
        rotY = rotY == null ? 0.0 : rotY;
        scale = scale == null ? 1.0 : scale;
    }
}
