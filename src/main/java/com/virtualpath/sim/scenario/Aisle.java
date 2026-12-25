package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Plant aisle with actual clear {@code width} and optional required {@code minWidth}, in millimetres.
 */
public record Aisle(
        @ValidId String id,
        @Size(min = 1, max = 200) String name,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double width,
        @DecimalMin(value = "0.0", inclusive = false) Double minWidth) {
}
