package com.virtualpath.sim.des;

import java.util.List;

import com.virtualpath.sim.scenario.SimulationDetail;

/**
 * Key performance indicators of one replication (scenario + seed).
 *
 * <p>Everything in this record is deterministic: running the same scenario with the same seed
 * and detail level reproduces identical values (and an identical event log).</p>
 *
 * <p>KPI window: {@code (warmup, horizon]} — activity at or before {@code warmup} is excluded,
 * activity at {@code horizon} is included. Event logs always start at t = 0 and cover the whole
 * run, independent of warm-up.</p>
 *
 * @param throughputUnits good units that finished their last route station inside the KPI window
 * @param leadTimeAvgSec mean of {@code completion - order.releaseAt} over those good units (0 if none)
 * @param leadTimeP95Sec 95th percentile of the same lead times, nearest-rank
 *                       ({@code index = ceil(0.95 * n) - 1} on the sorted samples; 0 if none)
 * @param onTimeRate orders completed in the KPI window whose last unit finished at or before
 *                   {@code dueAt}, divided by all orders completed in the window; orders without
 *                   {@code dueAt} count as on-time; 1.0 when no order completed in the window
 * @param scrapUnits units scrapped at any station in the KPI window
 * @param averageUtilization mean station utilization
 * @param maximumUtilization highest station utilization
 * @param bottlenecks bottleneck ranking (utilization descending, stationId ascending on ties)
 * @param warnings deterministic kernel warnings (for example unreachable explicit connections)
 */
public record SimKpi(
        String scenarioId,
        int seed,
        SimulationDetail detail,
        double horizonSec,
        double warmupSec,
        int throughputUnits,
        double leadTimeAvgSec,
        double leadTimeP95Sec,
        double onTimeRate,
        int ordersCompleted,
        int ordersOnTime,
        int scrapUnits,
        double averageUtilization,
        double maximumUtilization,
        List<StationKpi> stations,
        List<BottleneckRank> bottlenecks,
        List<String> warnings,
        int eventCount) {

    public SimKpi {
        stations = stations == null ? List.of() : List.copyOf(stations);
        bottlenecks = bottlenecks == null ? List.of() : List.copyOf(bottlenecks);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
