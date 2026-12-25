package com.virtualpath.sim.scenario;

/**
 * Raised when the {@code scenarioId} in the request body of a PUT differs from the path (HTTP 400).
 */
public class ScenarioIdMismatchException extends RuntimeException {

    private final String pathScenarioId;
    private final String bodyScenarioId;

    public ScenarioIdMismatchException(String pathScenarioId, String bodyScenarioId) {
        super("Path scenarioId '" + pathScenarioId + "' does not match request body scenarioId '"
                + bodyScenarioId + "'.");
        this.pathScenarioId = pathScenarioId;
        this.bodyScenarioId = bodyScenarioId;
    }

    public String getPathScenarioId() {
        return pathScenarioId;
    }

    public String getBodyScenarioId() {
        return bodyScenarioId;
    }
}
