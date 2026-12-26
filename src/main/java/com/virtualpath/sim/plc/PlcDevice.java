package com.virtualpath.sim.plc;

/**
 * One closed-loop plant device bound to PLC I/O bits. This is a flat, kind-discriminated record
 * (like {@link PlcOutput}); only the fields of the selected {@code kind} may be set.
 *
 * <p><strong>CYLINDER</strong> — double-acting cylinder with two valve outputs and two end
 * position sensors. Travels from 0 to 1 (extend) or 1 to 0 (retract) while exactly one valve is
 * energised; both or neither energised holds the current position (mid-stroke becomes
 * {@code STALLED}). {@code extendOutput} is required, {@code retractOutput} optional.
 * {@code strokeMs} is the extend travel time and the default for {@code retractMs};
 * {@code strokeJitterMs} adds a seeded uniform offset in {@code [-jitter, +jitter]}
 * (duration clamped to >= 1 ms). {@code initialPosition} is {@code RETRACTED} (default) or
 * {@code EXTENDED}. {@code extendedInput}/{@code retractedInput} are true only at the ends.
 *
 * <p><strong>VISION_STATION</strong> — inspection station triggered by {@code triggerOutput}
 * (rising into an idle station starts {@code BUSY} for {@code inspectionMs} plus seeded
 * {@code inspectionJitterMs} in {@code [-jitter, +jitter]}, clamped to >= 0 ms). At completion it
 * writes either {@code passBit} or {@code ngBit} ({@code nextDouble() < passProbability}, default
 * {@code 1.0}), holds the result while the trigger stays true, and clears both result bits when
 * the trigger goes false. A trigger drop during {@code BUSY} aborts the inspection (not counted).
 *
 * <p><strong>CONVEYOR</strong> — while {@code runOutput} is true the conveyor runs; every
 * {@code spacingMs} (starting at {@code offsetMs} after run start) the {@code partSensor} bit is
 * true for the first {@code presentMs} of each spacing period. Stopping resets the run elapsed
 * time and clears the sensor.
 *
 * @param id                      unique device id
 * @param kind                    {@code CYLINDER}, {@code VISION_STATION} or {@code CONVEYOR}
 * @param extendOutput            CYLINDER: extend valve bit (read by plant; Q/M/DBX)
 * @param retractOutput           CYLINDER: optional retract valve bit (read by plant; Q/M/DBX)
 * @param extendedInput           CYLINDER: extended end sensor bit (written by plant; I/M/DBX)
 * @param retractedInput          CYLINDER: retracted end sensor bit (written by plant; I/M/DBX)
 * @param strokeMs                CYLINDER: extend travel time in ms (>= 1)
 * @param retractMs               CYLINDER: optional retract travel time in ms (default strokeMs)
 * @param strokeJitterMs          CYLINDER: optional seeded uniform jitter in ms (default 0)
 * @param initialPosition         CYLINDER: optional {@code RETRACTED} (default) or {@code EXTENDED}
 * @param triggerOutput           VISION_STATION: trigger bit (read by plant; Q/M/DBX)
 * @param passBit                 VISION_STATION: PASS result bit (written by plant; I/M/DBX)
 * @param ngBit                   VISION_STATION: NG result bit (written by plant; I/M/DBX)
 * @param inspectionMs            VISION_STATION: inspection time in ms (>= 0)
 * @param inspectionJitterMs      VISION_STATION: optional seeded uniform jitter in ms (default 0)
 * @param passProbability         VISION_STATION: optional pass probability 0..1 (default 1.0)
 * @param runOutput               CONVEYOR: run command bit (read by plant; Q/M/DBX)
 * @param partSensor              CONVEYOR: part-present sensor bit (written by plant; I/M/DBX)
 * @param spacingMs               CONVEYOR: period between parts in ms (>= 1)
 * @param presentMs               CONVEYOR: sensor true time at the start of each period (1..spacingMs)
 * @param offsetMs                CONVEYOR: optional delay from run start to the first part (0..spacingMs-1)
 */
public record PlcDevice(
        String id,
        String kind,
        String extendOutput,
        String retractOutput,
        String extendedInput,
        String retractedInput,
        Long strokeMs,
        Long retractMs,
        Long strokeJitterMs,
        String initialPosition,
        String triggerOutput,
        String passBit,
        String ngBit,
        Long inspectionMs,
        Long inspectionJitterMs,
        Double passProbability,
        String runOutput,
        String partSensor,
        Long spacingMs,
        Long presentMs,
        Long offsetMs) {

    public static final String KIND_CYLINDER = "CYLINDER";
    public static final String KIND_VISION_STATION = "VISION_STATION";
    public static final String KIND_CONVEYOR = "CONVEYOR";
}
