package com.virtualpath.sim.snapshot;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body of {@code POST /api/v1/scenarios/{scenarioId}/snapshots}.
 *
 * @param label short human readable snapshot label (required, max 200 chars)
 * @param runIds optional simulation runs whose aggregate KPIs are stored with the snapshot
 * @param note optional free-form note (max 4000 chars)
 */
public record SnapshotRequest(
        @NotBlank @Size(max = 200) String label,
        List<@NotBlank String> runIds,
        @Size(max = 4000) String note) {
}
