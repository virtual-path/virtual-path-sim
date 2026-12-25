package com.virtualpath.sim.run;

import java.util.List;

import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.scenario.SimulationDetail;

/**
 * Persisted record of one simulation run ({@code <run-dir>/<runId>/run.json}).
 *
 * @param runId unique run identifier ({@code run_<16 hex>})
 * @param scenarioId simulated scenario
 * @param status always {@code COMPLETED} (runs execute synchronously)
 * @param createdAt UTC creation timestamp ({@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'})
 * @param detail event log detail level used for this run
 * @param seeds replication seeds in execution order
 * @param kpis per-seed KPIs in the same order as {@code seeds}
 * @param aggregate arithmetic mean of the per-seed KPIs
 * @param eventLogRefs NDJSON event log references in seed order
 */
public record SimRunRecord(
        String runId,
        String scenarioId,
        String status,
        String createdAt,
        SimulationDetail detail,
        List<Integer> seeds,
        List<SimKpi> kpis,
        KpiAggregate aggregate,
        List<EventLogRef> eventLogRefs) {

    public static final String STATUS_COMPLETED = "COMPLETED";

    public SimRunRecord {
        seeds = seeds == null ? List.of() : List.copyOf(seeds);
        kpis = kpis == null ? List.of() : List.copyOf(kpis);
        eventLogRefs = eventLogRefs == null ? List.of() : List.copyOf(eventLogRefs);
    }
}
