package com.virtualpath.sim.run;

import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;

import java.util.List;
import java.util.Objects;

/**
 * Validated, resolved input of one simulation run: the scenario passed the deterministic rule
 * engine, the seeds are non-empty/unique and the detail level is resolved.
 */
public record PreparedRun(Scenario scenario, List<Integer> seeds, SimulationDetail detail) {

    public PreparedRun {
        Objects.requireNonNull(scenario, "scenario");
        seeds = List.copyOf(Objects.requireNonNull(seeds, "seeds"));
        Objects.requireNonNull(detail, "detail");
    }
}
