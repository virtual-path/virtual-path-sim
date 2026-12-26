package com.virtualpath.sim.plc;

/**
 * Listing entry of a built-in PLC scenario example.
 *
 * @param id          example id ({@code GET /api/v1/plc/examples/{id}})
 * @param name        scenario display name
 * @param description scenario description
 * @param durationMs  simulated horizon in milliseconds
 * @param scanCycleMs resolved scan cycle in milliseconds
 * @param rungCount   number of rungs
 * @param eventCount  number of timed stimuli
 */
public record PlcExampleSummary(
        String id,
        String name,
        String description,
        long durationMs,
        long scanCycleMs,
        int rungCount,
        int eventCount) {
}
