package com.virtualpath.sim.plc;

/**
 * Final state of a {@code TON} / {@code TOF} timer instance.
 *
 * @param name          timer instance name
 * @param kind          {@code TON} or {@code TOF}
 * @param outputAddress output bit driven by the timer
 * @param presetMs      configured delay in milliseconds
 * @param elapsedMs     accumulated delay in milliseconds (clamped to {@code presetMs})
 * @param done          whether the timer output is on at the end of the run
 */
public record PlcTimerState(
        String name,
        String kind,
        String outputAddress,
        long presetMs,
        long elapsedMs,
        boolean done) {
}
