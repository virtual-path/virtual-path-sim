package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Shift window in simulation seconds, with optional identifier, display name and breaks.
 */
public record Shift(
        @Size(max = 128) @Pattern(regexp = ScenarioPatterns.ID_REGEX) String id,
        @Size(min = 1, max = 100) String name,
        @NotNull @DecimalMin("0.0") Double start,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) Double end,
        @Valid List<ShiftBreak> breaks) {

    public Shift {
        breaks = ModelCollections.immutable(breaks);
    }
}
