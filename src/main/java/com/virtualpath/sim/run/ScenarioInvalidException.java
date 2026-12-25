package com.virtualpath.sim.run;

import com.virtualpath.sim.validation.ValidationResult;
import com.virtualpath.sim.validation.Violation;

/**
 * Raised when {@code POST /api/v1/sim-runs} targets a stored scenario that fails rule validation.
 * The API answers HTTP 422 ({@code SCENARIO_INVALID}) and embeds the full
 * {@link ValidationResult} in the error body.
 */
public class ScenarioInvalidException extends RuntimeException {

    private final ValidationResult validationResult;

    public ScenarioInvalidException(ValidationResult validationResult) {
        super("Scenario '" + validationResult.scenarioId() + "' failed rule validation with "
                + validationResult.summary().errors() + " error(s) and cannot be simulated.");
        this.validationResult = validationResult;
    }

    public ValidationResult getValidationResult() {
        return validationResult;
    }

    /**
     * Human readable error-severity violations ({@code CODE: message}) used as {@code details}.
     */
    public java.util.List<String> errorDetails() {
        return validationResult.violations().stream()
                .filter(v -> v.severity() == com.virtualpath.sim.validation.Severity.error)
                .map(v -> v.code() + ": " + v.message())
                .toList();
    }

    public long errorCount() {
        return validationResult.violations().stream()
                .filter(v -> v.severity() == com.virtualpath.sim.validation.Severity.error)
                .count();
    }

    /** Convenience for tests: codes of the error violations in canonical order. */
    public java.util.List<String> errorCodes() {
        return validationResult.violations().stream()
                .filter(v -> v.severity() == com.virtualpath.sim.validation.Severity.error)
                .map(Violation::code)
                .toList();
    }
}
