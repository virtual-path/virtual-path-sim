package com.virtualpath.sim.run;

import java.util.List;

/**
 * Aggregate KPIs of a simulation run: the arithmetic mean of every per-seed {@code SimKpi}
 * scalar KPI ({@code throughputUnits}, {@code leadTimeAvgSec}, {@code leadTimeP95Sec},
 * {@code onTimeRate}, {@code ordersCompleted}, {@code ordersOnTime}, {@code scrapUnits},
 * {@code averageUtilization}, {@code maximumUtilization}) and of every per-station KPI.
 *
 * <p>{@code warnings} is the ordered union (first-seen order) of the warnings of all seeds.</p>
 */
public record KpiAggregate(
        int seedCount,
        double throughputUnits,
        double leadTimeAvgSec,
        double leadTimeP95Sec,
        double onTimeRate,
        double ordersCompleted,
        double ordersOnTime,
        double scrapUnits,
        double averageUtilization,
        double maximumUtilization,
        List<StationAggregate> stations,
        List<String> warnings) {

    public KpiAggregate {
        stations = stations == null ? List.of() : List.copyOf(stations);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
