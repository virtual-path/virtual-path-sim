package com.virtualpath.sim.run;

/**
 * One run's value for a scalar aggregate KPI and its delta against the baseline run (the first
 * run of the comparison).
 *
 * @param runId run identifier
 * @param value aggregate KPI value of this run
 * @param absoluteDelta {@code value - baseline}; 0 for the baseline run itself
 * @param percentageDelta {@code absoluteDelta / baseline * 100}; 0 for the baseline run, omitted
 *                        ({@code null}) for other runs when the baseline value is 0
 */
public record KpiValue(String runId, double value, double absoluteDelta, Double percentageDelta) {
}
