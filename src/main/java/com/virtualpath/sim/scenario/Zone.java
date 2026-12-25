package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Zone of the plant; contains at least one line.
 */
public record Zone(
        @ValidId String id,
        @Size(min = 1, max = 200) String name,
        @NotNull @Size(min = 1) @Valid List<Line> lines) {

    public Zone {
        lines = ModelCollections.immutable(lines);
    }
}
