package com.virtualpath.sim.plc;

/**
 * Output action of a rung.
 *
 * <p>{@code kind} is one of:
 * <ul>
 *   <li>{@code COIL} — writes the rung result to {@code address} every scan;</li>
 *   <li>{@code SET} — sets {@code address} to {@code true} when the rung result is {@code true}
 *       (leaves it unchanged otherwise);</li>
 *   <li>{@code RESET} — clears {@code address} to {@code false} when the rung result is
 *       {@code true} (leaves it unchanged otherwise);</li>
 *   <li>{@code TON} — on-delay timer {@code name}: turns {@code address} on after the rung result
 *       has been continuously {@code true} for {@code presetMs}; clears the elapsed time and
 *       output when the rung result becomes {@code false};</li>
 *   <li>{@code TOF} — off-delay timer {@code name}: {@code address} is on while the rung result is
 *       {@code true} and stays on for {@code presetMs} after it becomes {@code false};</li>
 *   <li>{@code CTU} — up-counter {@code name}: counts rising edges of the rung result; turns
 *       {@code address} on once the count reaches {@code preset}; while {@code resetAddress} is
 *       {@code true} (and takes priority) the count is cleared.</li>
 * </ul>
 *
 * @param kind         output kind ({@code COIL}, {@code SET}, {@code RESET}, {@code TON}, {@code TOF}, {@code CTU})
 * @param address      writable output bit address ({@code Qn.b}, {@code Mn.b} or {@code DBn.DBXk.b})
 * @param name         timer / counter instance name; required for {@code TON}, {@code TOF}, {@code CTU}, omitted otherwise
 * @param presetMs     timer preset in milliseconds; required for {@code TON}, {@code TOF}, omitted otherwise
 * @param preset       counter preset; required for {@code CTU}, omitted otherwise
 * @param resetAddress optional counter reset bit; only valid for {@code CTU}
 */
public record PlcOutput(
        String kind,
        String address,
        String name,
        Long presetMs,
        Integer preset,
        String resetAddress) {
}
