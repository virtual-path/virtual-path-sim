package com.virtualpath.sim.plc;

import java.util.List;

/**
 * Raised when a PLC scenario violates the simulator contract (invalid address, rung, event or
 * size limit). Mapped to {@code 400 INVALID_PLC_SCENARIO} with the individual problems in
 * {@code details}.
 */
public class PlcScenarioException extends RuntimeException {

    private final List<String> details;

    public PlcScenarioException(String message, List<String> details) {
        super(message);
        this.details = details == null ? List.of() : List.copyOf(details);
    }

    public List<String> details() {
        return details;
    }
}
