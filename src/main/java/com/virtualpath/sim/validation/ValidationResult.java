package com.virtualpath.sim.validation;

import java.util.List;

/**
 * Outcome of deterministic rule validation ({@code contracts/schemas/validation-result.v1.schema.json}).
 *
 * <p>A result is {@code valid} exactly when it contains no {@code error}-severity violation.</p>
 */
public record ValidationResult(
        String schemaVersion,
        String scenarioId,
        boolean valid,
        List<Violation> violations,
        ValidationSummary summary) {

    public ValidationResult {
        violations = violations == null ? List.of() : List.copyOf(violations);
    }
}
