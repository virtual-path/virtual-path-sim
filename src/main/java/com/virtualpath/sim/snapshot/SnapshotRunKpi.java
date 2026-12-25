package com.virtualpath.sim.snapshot;

import java.util.List;

import com.virtualpath.sim.run.KpiAggregate;

/**
 * KPI summary of one simulation run attached to a snapshot.
 */
public record SnapshotRunKpi(String runId, String scenarioId, List<Integer> seeds, KpiAggregate aggregate) {

    public SnapshotRunKpi {
        seeds = seeds == null ? List.of() : List.copyOf(seeds);
    }
}
