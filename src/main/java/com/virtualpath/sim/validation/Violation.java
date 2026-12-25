package com.virtualpath.sim.validation;

import java.util.List;

/**
 * One rule violation ({@code $defs/violation} of ValidationResult v1).
 *
 * @param code stable UPPER_SNAKE_CASE rule code, e.g. {@code LAYOUT_FOOTPRINT_OVERLAP}
 * @param severity {@code error}, {@code warning} or {@code info}
 * @param entityIds ids of the scenario entities involved (sorted, unique, may be empty)
 * @param message human readable description
 * @param fixHint optional remediation hint; omitted from JSON when {@code null}
 */
public record Violation(
        String code,
        Severity severity,
        List<String> entityIds,
        String message,
        String fixHint) {

    public Violation {
        entityIds = entityIds == null ? List.of() : List.copyOf(entityIds);
    }
}
