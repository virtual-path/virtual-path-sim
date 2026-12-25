package com.virtualpath.sim.des;

import java.util.List;

/**
 * Complete output of one DES replication: deterministic KPIs plus the event log.
 * The event log is ordered by non-decreasing simulation time {@code t}.
 */
public record SimulationResult(SimKpi kpi, List<SimEvent> events) {

    public SimulationResult {
        events = events == null ? List.of() : List.copyOf(events);
    }
}
