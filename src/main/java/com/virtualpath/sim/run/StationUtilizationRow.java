package com.virtualpath.sim.run;

import java.util.List;

/**
 * One row of the per-station utilization table: a station id (rows sorted ascending), the
 * baseline run's utilization (when the baseline run simulates that station) and one cell per run.
 */
public record StationUtilizationRow(String stationId, Double baseline, List<StationUtilizationCell> values) {

    public StationUtilizationRow {
        values = values == null ? List.of() : List.copyOf(values);
    }
}
