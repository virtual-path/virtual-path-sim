package com.virtualpath.sim.scenario;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Process characteristics of a station. Only {@code cycleTime} is required.
 */
public record Process(
        @NotNull @Valid Distribution cycleTime,
        @DecimalMin("0.0") Double setup,
        @DecimalMin(value = "0.0", inclusive = false) Double mtbf,
        @DecimalMin("0.0") Double mttr,
        @DecimalMin("0.0") @DecimalMax("1.0") Double scrapRate) {
}
