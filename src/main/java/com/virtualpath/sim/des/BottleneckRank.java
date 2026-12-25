package com.virtualpath.sim.des;

/**
 * One entry of the bottleneck ranking.
 *
 * <p>Criterion: stations are ranked by {@code utilization} ({@code processing + setup} share of
 * available shift time in the KPI window) in descending order; ties are broken by
 * {@code stationId} ascending. Rank 1 is the primary constraint.</p>
 */
public record BottleneckRank(
        int rank,
        String stationId,
        double utilization,
        double blockedFraction,
        double starvedFraction) {
}
