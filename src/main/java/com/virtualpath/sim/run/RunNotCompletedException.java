package com.virtualpath.sim.run;

/**
 * Raised when the NDJSON event log of a run is requested before the run reached
 * {@code COMPLETED} (HTTP 409, {@code RUN_NOT_COMPLETED}).
 */
public class RunNotCompletedException extends RuntimeException {

    private final String runId;
    private final String status;

    public RunNotCompletedException(String runId, String status, String error) {
        super(buildMessage(runId, status, error));
        this.runId = runId;
        this.status = status;
    }

    public String getRunId() {
        return runId;
    }

    public String getStatus() {
        return status;
    }

    private static String buildMessage(String runId, String status, String error) {
        if (SimRunRecord.STATUS_FAILED.equals(status)) {
            String detail = error == null || error.isBlank() ? "." : ": " + error;
            return "Simulation run '" + runId + "' has status FAILED" + detail;
        }
        return "Simulation run '" + runId + "' has status " + (status == null ? "UNKNOWN" : status)
                + "; event logs are available once the run is COMPLETED.";
    }
}
