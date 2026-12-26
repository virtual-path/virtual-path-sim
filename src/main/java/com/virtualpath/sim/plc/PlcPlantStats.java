package com.virtualpath.sim.plc;

/**
 * Per-device statistics and final state of a closed-loop plant device. Fields that do not apply
 * to the device {@code kind} are {@code null} and omitted from JSON.
 *
 * <p>CYLINDER: {@code state} is {@code RETRACTED}, {@code EXTENDED}, {@code EXTENDING},
 * {@code RETRACTING} or {@code STALLED}; {@code extendCount}/{@code retractCount} count completed
 * strokes, {@code movingMs} is time spent travelling and {@code stalledMs} time held mid-stroke
 * without a single active valve.
 *
 * <p>VISION_STATION: {@code state} is {@code IDLE}, {@code BUSY}, {@code PASS} or {@code NG};
 * {@code inspections}/{@code passCount}/{@code ngCount} count completed inspections,
 * {@code yieldRate} is {@code passCount / inspections} (omitted when no inspection completed) and
 * {@code busyMs} is the time spent inspecting.
 *
 * <p>CONVEYOR: {@code state} is {@code STOPPED} or {@code RUNNING}; {@code partsDetected} counts
 * sensor rising edges and {@code runningMs} is the total time the conveyor ran.
 *
 * @param deviceId      device id
 * @param kind          device kind
 * @param state         final device state
 * @param extendCount   CYLINDER: completed extend strokes
 * @param retractCount  CYLINDER: completed retract strokes
 * @param movingMs      CYLINDER: total travel time in ms
 * @param stalledMs     CYLINDER: total mid-stroke hold time in ms
 * @param inspections   VISION_STATION: completed inspections
 * @param passCount     VISION_STATION: PASS results
 * @param ngCount       VISION_STATION: NG results
 * @param yieldRate     VISION_STATION: passCount / inspections, omitted when inspections == 0
 * @param busyMs        VISION_STATION: time spent in BUSY in ms
 * @param partsDetected CONVEYOR: sensor rising edges
 * @param runningMs     CONVEYOR: total run time in ms
 */
public record PlcPlantStats(
        String deviceId,
        String kind,
        String state,
        Integer extendCount,
        Integer retractCount,
        Long movingMs,
        Long stalledMs,
        Integer inspections,
        Integer passCount,
        Integer ngCount,
        Double yieldRate,
        Long busyMs,
        Integer partsDetected,
        Long runningMs) {
}
