package com.virtualpath.sim.api;

import java.util.List;

import com.virtualpath.sim.validation.ValidationResult;

/**
 * Uniform JSON error body returned by {@link ApiExceptionHandler}.
 *
 * @param error stable machine-readable error code, e.g. {@code SCENARIO_NOT_FOUND}
 * @param message human readable explanation
 * @param details optional list of individual validation problems; omitted from JSON when {@code null}
 * @param validation optional full rule validation result; only present for
 *                   {@code 422 SCENARIO_INVALID} (omitted from JSON when {@code null})
 */
public record ApiError(String error, String message, List<String> details, ValidationResult validation) {

    public ApiError(String error, String message, List<String> details) {
        this(error, message, details, null);
    }
}
