package com.virtualpath.sim.snapshot;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Immutable snapshot of a stored scenario at a point in time.
 *
 * @param snapshotId unique snapshot id ({@code snp_<16 hex>})
 * @param scenarioId scenario the snapshot was taken from
 * @param label human readable label
 * @param note optional free-form note
 * @param createdAt UTC creation timestamp ({@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'})
 * @param contentHash SHA-256 (lowercase hex) of the compact JSON serialization of {@code scenario}
 *                    exactly as returned by {@code GET /api/v1/scenarios/{scenarioId}}
 * @param runIds run ids whose KPI summaries were attached (request order, de-duplicated)
 * @param runKpis KPI summaries of {@code runIds} in the same order
 * @param scenario deep, immutable copy of the scenario document at snapshot time; later scenario
 *                 updates never affect it
 */
public record SnapshotRecord(
        String snapshotId,
        String scenarioId,
        String label,
        String note,
        String createdAt,
        String contentHash,
        List<String> runIds,
        List<SnapshotRunKpi> runKpis,
        JsonNode scenario) {

    public SnapshotRecord {
        runIds = runIds == null ? List.of() : List.copyOf(runIds);
        runKpis = runKpis == null ? List.of() : List.copyOf(runKpis);
        scenario = scenario == null ? null : scenario.deepCopy();
    }

    /**
     * Returns the scenario document; the stored node is never mutated after construction.
     */
    @Override
    public JsonNode scenario() {
        return scenario;
    }
}
