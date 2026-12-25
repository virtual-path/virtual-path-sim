package com.virtualpath.sim.run;

/**
 * One run's cell of the per-station utilization table.
 *
 * @param runId run identifier
 * @param utilization aggregate station utilization of this run; {@code null} when the station does
 *                    not exist in that run's scenario
 * @param absoluteDelta {@code utilization - baseline}; 0 for the baseline run; {@code null} when
 *                      either value is missing
 * @param percentageDelta {@code absoluteDelta / baseline * 100}; 0 for the baseline run, omitted
 *                        ({@code null}) when the baseline value is missing or 0
 */
public record StationUtilizationCell(String runId, Double utilization, Double absoluteDelta,
        Double percentageDelta) {
}
