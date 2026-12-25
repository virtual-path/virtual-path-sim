package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Capacity of one station buffer (number of items, zero or more).
 */
public record BufferCapacity(
        @NotNull @Min(0) Integer capacity) {
}
