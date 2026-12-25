package com.virtualpath.sim.scenario;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Canonical units of Scenario v1: millimetres, seconds and a Y-up right-handed frame.
 */
public record Units(
        @NotBlank @Pattern(regexp = "mm", message = "must be \"mm\"") String length,
        @NotBlank @Pattern(regexp = "s", message = "must be \"s\"") String time,
        @NotBlank @Pattern(regexp = "Y", message = "must be \"Y\"") String upAxis) {
}
