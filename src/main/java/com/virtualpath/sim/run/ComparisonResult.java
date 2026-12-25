package com.virtualpath.sim.run;

import java.util.List;

/**
 * Result of {@code POST /api/v1/comparisons}.
 *
 * @param baselineRunId the first run of {@code runIds}; every delta is relative to it
 * @param runIds run ids in request order
 * @param runs per-run aggregate KPIs in request order
 * @param kpis scalar KPI delta table, one row per KPI in fixed order: throughputUnits,
 *             leadTimeAvgSec, leadTimeP95Sec, onTimeRate, ordersCompleted, ordersOnTime,
 *             scrapUnits, averageUtilization, maximumUtilization
 * @param stations per-station utilization table, rows sorted by stationId ascending
 */
public record ComparisonResult(
        String baselineRunId,
        List<String> runIds,
        List<RunAggregateView> runs,
        List<KpiDeltaRow> kpis,
        List<StationUtilizationRow> stations) {

    public ComparisonResult {
        runIds = runIds == null ? List.of() : List.copyOf(runIds);
        runs = runs == null ? List.of() : List.copyOf(runs);
        kpis = kpis == null ? List.of() : List.copyOf(kpis);
        stations = stations == null ? List.of() : List.copyOf(stations);
    }
}
