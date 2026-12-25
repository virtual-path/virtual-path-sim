package com.virtualpath.sim.api;

import java.util.List;

/**
 * Uniform JSON error body returned by {@link ApiExceptionHandler}.
 *
 * @param error stable machine-readable error code, e.g. {@code SCENARIO_NOT_FOUND}
 * @param message human readable explanation
 * @param details optional list of individual validation problems; omitted from JSON when {@code null}
 */
public record ApiError(String error, String message, List<String> details) {
}
