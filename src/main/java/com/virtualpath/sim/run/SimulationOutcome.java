package com.virtualpath.sim.run;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimKpi;

/**
 * Raw outcome of simulating every seed of a {@link PreparedRun}.
 *
 * @param kpis per-seed KPIs in request seed order
 * @param aggregate arithmetic mean of the per-seed KPIs
 * @param eventsBySeed event log of every seed, keyed by seed
 */
public record SimulationOutcome(
        List<SimKpi> kpis,
        KpiAggregate aggregate,
        Map<Integer, List<SimEvent>> eventsBySeed) {

    public SimulationOutcome {
        kpis = List.copyOf(Objects.requireNonNull(kpis, "kpis"));
        Objects.requireNonNull(aggregate, "aggregate");
        eventsBySeed = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(eventsBySeed, "eventsBySeed")));
    }
}
