package com.virtualpath.sim.snapshot;

/**
 * Raised when a snapshot cannot be persisted (HTTP 500, {@code SNAPSHOT_STORAGE_ERROR}).
 */
public class SnapshotStorageException extends RuntimeException {

    public SnapshotStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
