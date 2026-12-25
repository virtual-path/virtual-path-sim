package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.DecimalMin;

/**
 * Directed material-flow link from one station to another. {@code type} defaults to
 * {@code conveyor} and {@code travelTime} (seconds) to 0.
 */
public record Connection(
        @ValidId String from,
        @ValidId String to,
        ConnectionType type,
        @DecimalMin("0.0") Double travelTime) {

    public Connection {
        type = type == null ? ConnectionType.conveyor : type;
        travelTime = travelTime == null ? 0.0 : travelTime;
    }
}
