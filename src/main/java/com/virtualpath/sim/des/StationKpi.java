package com.virtualpath.sim.des;

/**
 * Per-station KPI of one replication, measured inside the KPI window {@code (warmup, horizon]}
 * and, for time based values, inside the shift calendar (breaks and off-shift time excluded).
 *
 * <p>Fractions ({@code processingFraction} .. {@code idleFraction}) are seconds divided by
 * {@code availableSec} within the KPI window; they add up to 1 when {@code availableSec > 0}
 * and are 0 otherwise. {@code utilization = processingFraction + setupFraction}.</p>
 *
 * <p>OEE (documented formulas):</p>
 * <ul>
 *   <li>{@code availability = 1 - downFraction} (0 when no available shift time)</li>
 *   <li>{@code performance = meanCycleTimeSec * processedUnits / (availableSec - downSec)}
 *       where {@code processedUnits = completedUnits + scrapUnits}; 0 when the denominator is 0.
 *       The ideal rate is one unit per mean cycle time, so blocked/starved time lowers
 *       performance.</li>
 *   <li>{@code quality = completedUnits / processedUnits}; 0 when nothing was processed</li>
 *   <li>{@code oee = availability * performance * quality}</li>
 * </ul>
 *
 * @param availableSec shift-on seconds inside the KPI window (shift windows minus breaks)
 * @param completedUnits good units that finished their visit at this station in the KPI window
 * @param scrapUnits units scrapped at this station in the KPI window
 */
public record StationKpi(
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
        int completedUnits,
        int scrapUnits,
        double availability,
        double performance,
        double quality,
        double oee) {
}
