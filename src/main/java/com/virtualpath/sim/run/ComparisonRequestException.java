package com.virtualpath.sim.run;

/**
 * Raised when a comparison request is semantically invalid, for example duplicate run ids
 * (HTTP 400, {@code INVALID_COMPARISON_REQUEST}).
 */
public class ComparisonRequestException extends RuntimeException {

    public ComparisonRequestException(String message) {
        super(message);
    }
}
