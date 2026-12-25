package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Production line inside a zone; contains at least one station.
 */
public record Line(
        @ValidId String id,
        @Size(min = 1, max = 200) String name,
        @NotNull @Size(min = 1) @Valid List<Station> stations) {

    public Line {
        stations = ModelCollections.immutable(stations);
    }
}
