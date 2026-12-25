package com.virtualpath.sim.run;

/**
 * Raised when a {@code POST /api/v1/sim-runs} body is well-formed but semantically invalid, for
 * example duplicate seeds (HTTP 400, {@code INVALID_RUN_REQUEST}).
 */
public class RunRequestException extends RuntimeException {

    public RunRequestException(String message) {
        super(message);
    }
}
