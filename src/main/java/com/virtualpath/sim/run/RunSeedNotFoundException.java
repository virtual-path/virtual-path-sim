package com.virtualpath.sim.run;

/**
 * Raised when a seed has no event log in the given run (HTTP 404, {@code RUN_SEED_NOT_FOUND}).
 */
public class RunSeedNotFoundException extends RuntimeException {

    private final String runId;
    private final int seed;

    public RunSeedNotFoundException(String runId, int seed) {
        super("Simulation run '" + runId + "' has no event log for seed " + seed + ".");
        this.runId = runId;
        this.seed = seed;
    }

    public String getRunId() {
        return runId;
    }

    public int getSeed() {
        return seed;
    }
}
