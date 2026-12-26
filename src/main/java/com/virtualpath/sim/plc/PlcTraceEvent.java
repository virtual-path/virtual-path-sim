package com.virtualpath.sim.plc;

/**
 * One change recorded during a run.
 *
 * @param tMs     scan time in milliseconds at which the change was applied
 * @param kind    {@code INPUT} (I bit stimulus), {@code MEMORY} (M bit stimulus), {@code DB}
 *                (data block write stimulus) or {@code OUTPUT} (bit written by a rung, timer or counter)
 * @param address canonical address of the changed location
 * @param value   new value: {@link Boolean} for bit changes, {@link Integer}/{@link Long} for data block writes
 */
public record PlcTraceEvent(
        long tMs,
        String kind,
        String address,
        Object value) {
}
