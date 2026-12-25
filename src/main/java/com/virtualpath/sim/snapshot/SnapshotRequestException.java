package com.virtualpath.sim.snapshot;

/**
 * Raised when a snapshot request is semantically invalid, for example a run id that belongs to a
 * different scenario (HTTP 400, {@code INVALID_SNAPSHOT_REQUEST}).
 */
public class SnapshotRequestException extends RuntimeException {

    public SnapshotRequestException(String message) {
        super(message);
    }
}
