package com.virtualpath.sim.plc;

import java.util.List;
import java.util.Map;

/**
 * Deterministic result of a PLC scenario run.
 *
 * @param schemaVersion fixed {@code "1.0"}
 * @param name          scenario name
 * @param durationMs    simulated horizon in milliseconds
 * @param scanCycleMs   scan cycle in milliseconds
 * @param scanCount     number of executed scans ({@code floor(durationMs / scanCycleMs) + 1})
 * @param outputs       final values of every referenced output bit ({@code Qn.b})
 * @param inputs        final values of every referenced input bit ({@code In.b})
 * @param memoryBits    final values of every referenced memory bit ({@code Mn.b})
 * @param dataBlocks    final 16-bit words of every touched data block ({@code DBn} → word list)
 * @param timers        final state of timer instances sorted by name
 * @param counters      final state of counter instances sorted by name
 * @param outputStats   per-output transition count and total on-time, sorted by address
 * @param plantStats    per-device statistics and final state of the closed-loop plant, in device
 *                      order; omitted when the scenario has no {@code plant}
 * @param kpis          aggregate plant KPIs; omitted when the scenario has no {@code plant}
 * @param trace         ordered change log ({@code INPUT}, {@code MEMORY}, {@code DB},
 *                      {@code OUTPUT} and {@code PLANT} device state changes)
 */
public record PlcRunResult(
        String schemaVersion,
        String name,
        long durationMs,
        long scanCycleMs,
        int scanCount,
        Map<String, Boolean> outputs,
        Map<String, Boolean> inputs,
        Map<String, Boolean> memoryBits,
        Map<String, List<Integer>> dataBlocks,
        List<PlcTimerState> timers,
        List<PlcCounterState> counters,
        List<PlcOutputStats> outputStats,
        List<PlcPlantStats> plantStats,
        PlcKpis kpis,
        List<PlcTraceEvent> trace) {
}
