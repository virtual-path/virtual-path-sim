package com.virtualpath.sim.snapshot;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Persistent store of immutable scenario snapshots.
 */
public interface SnapshotStore {

    /**
     * Generates a new unique snapshot id ({@code snp_<16 hex>}).
     */
    String newSnapshotId();

    /**
     * Persists a snapshot; snapshots are never modified afterwards.
     */
    SnapshotRecord create(SnapshotRecord record);

    /**
     * Finds a snapshot by id.
     */
    Optional<SnapshotRecord> findById(String snapshotId);

    /**
     * Snapshots of one scenario, newest first (createdAt descending, then snapshotId descending).
     */
    List<SnapshotRecord> findByScenarioId(String scenarioId);

    /**
     * Directory holding the snapshots (absolute, normalized).
     */
    Path getDirectory();
}
