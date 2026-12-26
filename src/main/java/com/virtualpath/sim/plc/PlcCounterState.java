package com.virtualpath.sim.plc;

/**
 * Final state of a {@code CTU} up-counter instance.
 *
 * @param name          counter instance name
 * @param outputAddress output bit driven by the counter ({@code count >= preset})
 * @param preset        configured preset count
 * @param resetAddress  optional reset bit; {@code null} when no reset input is wired
 * @param count         accumulated rising edges since the last reset
 * @param done          whether {@code count >= preset} at the end of the run
 */
public record PlcCounterState(
        String name,
        String outputAddress,
        int preset,
        String resetAddress,
        int count,
        boolean done) {
}
