package com.virtualpath.sim.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.virtualpath.sim.des.DesKernel;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.des.SimulationResult;

/**
 * Default {@link RunSimulator}: replays every seed through the pure-Java {@link DesKernel} and
 * aggregates the per-seed KPIs. The kernel keeps no mutable state between calls, so a single
 * instance is safe for concurrent async runs.
 */
@Component
public class DesRunSimulator implements RunSimulator {

    private final DesKernel kernel = new DesKernel();

    @Override
    public SimulationOutcome simulate(PreparedRun prepared) {
        List<Integer> seeds = prepared.seeds();
        List<SimKpi> kpis = new ArrayList<>(seeds.size());
        Map<Integer, List<SimEvent>> eventsBySeed = new LinkedHashMap<>();
        for (int seed : seeds) {
            SimulationResult result = kernel.run(prepared.scenario(), seed, prepared.detail());
            kpis.add(result.kpi());
            eventsBySeed.put(seed, result.events());
        }
        return new SimulationOutcome(kpis, KpiAggregator.aggregate(kpis), eventsBySeed);
    }
}
