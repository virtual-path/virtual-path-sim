package com.virtualpath.sim.plc;

/**
 * One change recorded during a run.
 *
 * @param tMs     scan time in milliseconds at which the change was applied
 * @param kind    {@code INPUT} (I bit stimulus or plant-driven sensor), {@code MEMORY} (M bit
 *                stimulus or plant result bit), {@code DB} (data block write), {@code OUTPUT} (bit
 *                written by a rung, timer or counter) or {@code PLANT} (device state transition,
 *                e.g. {@code RETRACTED -> EXTENDING -> EXTENDED}, {@code BUSY -> PASS}, {@code RUNNING})
 * @param address canonical address of the changed location, or the device id for {@code PLANT} events
 * @param value   new value: {@link Boolean} for bit changes, {@link Integer}/{@link Long} for data
 *                block writes, {@link String} state name for {@code PLANT} events
 */
public record PlcTraceEvent(
        long tMs,
        String kind,
        String address,
        Object value) {
}
