package com.virtualpath.sim.run;

/**
 * Raised when an async run cannot be accepted because the bounded background executor queue is
 * full (HTTP 503, {@code RUN_QUEUE_FULL}). The run record has already been persisted as
 * {@code FAILED} with the rejection reason.
 */
public class RunQueueFullException extends RuntimeException {

    private final String runId;

    public RunQueueFullException(String runId) {
        super("The async run queue is full; simulation run '" + runId + "' was rejected and recorded as FAILED.");
        this.runId = runId;
    }

    public String getRunId() {
        return runId;
    }
}
