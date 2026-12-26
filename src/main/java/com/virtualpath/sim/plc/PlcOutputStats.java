package com.virtualpath.sim.plc;

/**
 * Per-output (Q area) statistics over the whole run.
 *
 * @param address     canonical output address, e.g. {@code Q0.0}
 * @param transitions number of value changes (on or off)
 * @param onMs        total time the output was on in milliseconds
 */
public record PlcOutputStats(
        String address,
        int transitions,
        long onMs) {
}
