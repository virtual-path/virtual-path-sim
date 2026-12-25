package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Optional scenario metadata: author, UTC ISO-8601 creation timestamp and notes.
 */
public record Metadata(
        @Size(max = 128) String author,
        @Pattern(regexp = ScenarioPatterns.TIMESTAMP_REGEX) String createdAt,
        @Size(max = 4000) String notes) {
}
