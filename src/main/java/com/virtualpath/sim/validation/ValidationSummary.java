package com.virtualpath.sim.validation;

/**
 * Violation counts by severity ({@code $defs/summary} of ValidationResult v1).
 */
public record ValidationSummary(int errors, int warnings, int infos) {
}
