package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Work order for a product. {@code releaseAt} defaults to 0 s and {@code priority} to 0.
 */
public record Order(
        @ValidId String id,
        @ValidId String productId,
        @NotNull @Min(1) Integer qty,
        @DecimalMin("0.0") Double releaseAt,
        @DecimalMin("0.0") Double dueAt,
        @Min(0) @Max(100) Integer priority) {

    public Order {
        releaseAt = releaseAt == null ? 0.0 : releaseAt;
        priority = priority == null ? 0 : priority;
    }
}
