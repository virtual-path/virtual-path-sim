package com.virtualpath.sim.snapshot;

/**
 * Raised when a snapshot id is unknown for the given scenario (HTTP 404,
 * {@code SNAPSHOT_NOT_FOUND}).
 */
public class SnapshotNotFoundException extends RuntimeException {

    private final String scenarioId;
    private final String snapshotId;

    public SnapshotNotFoundException(String scenarioId, String snapshotId) {
        super("Snapshot '" + snapshotId + "' of scenario '" + scenarioId + "' was not found.");
        this.scenarioId = scenarioId;
        this.snapshotId = snapshotId;
    }

    public String getScenarioId() {
        return scenarioId;
    }

    public String getSnapshotId() {
        return snapshotId;
    }
}
