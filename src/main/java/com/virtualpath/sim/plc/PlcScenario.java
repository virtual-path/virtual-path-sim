package com.virtualpath.sim.plc;

import java.util.List;

/**
 * A deterministic PLC scan-cycle scenario (PlcScenario v1 contract): a ladder program, an
 * optional list of timed stimuli and the simulated horizon.
 *
 * @param schemaVersion fixed {@code "1.0"}
 * @param name          scenario display name
 * @param description   optional description
 * @param durationMs    simulated horizon in milliseconds (1..3600000)
 * @param scanCycleMs   optional scan cycle in milliseconds (default 10, 1..60000)
 * @param program       ladder program (required)
 * @param events        optional timed stimuli; defaults to none
 */
public record PlcScenario(
        String schemaVersion,
        String name,
        String description,
        Long durationMs,
        Long scanCycleMs,
        PlcProgram program,
        List<PlcEvent> events) {
}
