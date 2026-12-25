package com.virtualpath.sim.run;

/**
 * Per-station mean KPIs across the seeds of a simulation run (see {@link KpiAggregator}).
 * Every field is the arithmetic mean of the per-seed {@code StationKpi} values for the same
 * {@code stationId}; unit counters are fractional when the mean is not an integer.
 */
public record StationAggregate(
        String stationId,
        double availableSec,
        double processingSec,
        double setupSec,
        double blockedSec,
        double starvedSec,
        double downSec,
        double idleSec,
        double utilization,
        double processingFraction,
        double setupFraction,
        double blockedFraction,
        double starvedFraction,
        double downFraction,
        double idleFraction,
        double completedUnits,
        double scrapUnits,
        double availability,
        double performance,
        double quality,
        double oee) {
}
