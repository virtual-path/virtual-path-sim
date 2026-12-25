package com.virtualpath.sim.run;

import java.util.Map;

/**
 * Raised when a run id is not present in the run store (HTTP 404, {@code RUN_NOT_FOUND}).
 */
public class RunNotFoundException extends RuntimeException {

    private final String runId;

    public RunNotFoundException(String runId) {
        super("Simulation run '" + runId + "' was not found.");
        this.runId = runId;
    }

    public String getRunId() {
        return runId;
    }
}
