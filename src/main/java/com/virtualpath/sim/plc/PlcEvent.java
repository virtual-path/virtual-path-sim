package com.virtualpath.sim.plc;

/**
 * One timed stimulus of a PLC scenario, applied before the scan at the first scan time
 * {@code >= atMs}.
 *
 * <p>{@code kind} is one of:
 * <ul>
 *   <li>{@code SET_BIT} / {@code CLEAR_BIT} — set or clear an input, memory or DB bit
 *       ({@code In.b}, {@code Mn.b}, {@code DBn.DBXk.b}); {@code value} and {@code durationMs}
 *       must be omitted;</li>
 *   <li>{@code PULSE_BIT} — set the bit at {@code atMs} and clear it again after
 *       {@code durationMs} (the clear is applied before the first scan {@code >= atMs + durationMs});
 *       the pulse must finish within the scenario duration;</li>
 *   <li>{@code WRITE_VALUE} — write an unsigned number to a numeric data block operand
 *       ({@code DBn.DBBk}, {@code DBn.DBWk}, {@code DBn.DBDk}); {@code value} is required and
 *       {@code durationMs} must be omitted.</li>
 * </ul>
 *
 * @param atMs       event time in milliseconds (0..durationMs)
 * @param kind       {@code SET_BIT}, {@code CLEAR_BIT}, {@code PULSE_BIT} or {@code WRITE_VALUE}
 * @param address    target address
 * @param value      unsigned value for {@code WRITE_VALUE}; omitted otherwise
 * @param durationMs pulse length in milliseconds for {@code PULSE_BIT}; omitted otherwise
 */
public record PlcEvent(
        Long atMs,
        String kind,
        String address,
        Long value,
        Long durationMs) {
}
