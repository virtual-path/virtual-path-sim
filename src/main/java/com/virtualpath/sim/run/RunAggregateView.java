package com.virtualpath.sim.run;

import java.util.List;

import com.virtualpath.sim.scenario.SimulationDetail;

/**
 * One run listed inside a comparison: identity plus aggregate KPIs.
 */
public record RunAggregateView(
        String runId,
        String scenarioId,
        String createdAt,
        SimulationDetail detail,
        List<Integer> seeds,
        KpiAggregate aggregate) {

    public RunAggregateView {
        seeds = seeds == null ? List.of() : List.copyOf(seeds);
    }
}
