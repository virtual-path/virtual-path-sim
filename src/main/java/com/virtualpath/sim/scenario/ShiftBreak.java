package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Break window inside a shift, in simulation seconds.
 */
public record ShiftBreak(
        @NotNull @DecimalMin("0.0") Double start,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double end) {
}
