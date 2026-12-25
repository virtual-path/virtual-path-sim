package com.virtualpath.sim.run;

import java.util.List;

import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.scenario.SimulationDetail;

/**
 * Persisted record of one simulation run ({@code <run-dir>/<runId>/run.json}).
 *
 * @param runId unique run identifier ({@code run_<16 hex>})
 * @param scenarioId simulated scenario
 * @param status {@code QUEUED} (async runs waiting for a worker), {@code RUNNING} (async run in
 *               progress), {@code COMPLETED} (KPIs and event logs available) or {@code FAILED}
 *               (async run did not complete; see {@code error})
 * @param createdAt UTC creation timestamp ({@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'})
 * @param detail event log detail level used for this run
 * @param seeds replication seeds in execution order
 * @param kpis per-seed KPIs in the same order as {@code seeds} (empty until {@code COMPLETED})
 * @param aggregate arithmetic mean of the per-seed KPIs ({@code null} until {@code COMPLETED})
 * @param eventLogRefs NDJSON event log references in seed order (empty until {@code COMPLETED})
 * @param error human-readable failure reason for {@code FAILED} runs, {@code null} otherwise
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
        List<EventLogRef> eventLogRefs,
        String error) {

    public static final String STATUS_QUEUED = "QUEUED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";

    public SimRunRecord {
        seeds = seeds == null ? List.of() : List.copyOf(seeds);
        kpis = kpis == null ? List.of() : List.copyOf(kpis);
        eventLogRefs = eventLogRefs == null ? List.of() : List.copyOf(eventLogRefs);
    }

    /**
     * Backwards-compatible constructor for records without an error message (all completed runs
     * and pending runs before a failure).
     */
    public SimRunRecord(
            String runId,
            String scenarioId,
            String status,
            String createdAt,
            SimulationDetail detail,
            List<Integer> seeds,
            List<SimKpi> kpis,
            KpiAggregate aggregate,
            List<EventLogRef> eventLogRefs) {
        this(runId, scenarioId, status, createdAt, detail, seeds, kpis, aggregate, eventLogRefs, null);
    }
}
