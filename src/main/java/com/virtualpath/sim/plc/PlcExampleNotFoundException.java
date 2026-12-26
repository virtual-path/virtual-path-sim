package com.virtualpath.sim.plc;

/**
 * Raised when a built-in PLC scenario example id is unknown; mapped to
 * {@code 404 PLC_EXAMPLE_NOT_FOUND}.
 */
public class PlcExampleNotFoundException extends RuntimeException {

    public PlcExampleNotFoundException(String exampleId) {
        super("PLC example '" + exampleId + "' was not found.");
    }
}
