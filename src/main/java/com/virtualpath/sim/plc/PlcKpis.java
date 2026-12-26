package com.virtualpath.sim.plc;

/**
 * Aggregate plant KPIs of a closed-loop run (sum over all plant devices).
 *
 * @param cylindersExtended    completed cylinder extend strokes
 * @param cylindersRetracted   completed cylinder retract strokes
 * @param cylinderMovingMs     total cylinder travel time in ms
 * @param cylinderStalledMs    total mid-stroke hold time in ms
 * @param inspections          completed vision inspections
 * @param passed               PASS results
 * @param rejected             NG results
 * @param yieldRate            {@code passed / inspections}, omitted when {@code inspections == 0}
 * @param visionBusyMs         total vision inspection time in ms
 * @param partsDetected        conveyor sensor rising edges (parts detected)
 * @param conveyorRunningMs    total conveyor run time in ms
 */
public record PlcKpis(
        int cylindersExtended,
        int cylindersRetracted,
        long cylinderMovingMs,
        long cylinderStalledMs,
        int inspections,
        int passed,
        int rejected,
        Double yieldRate,
        long visionBusyMs,
        int partsDetected,
        long conveyorRunningMs) {
}
