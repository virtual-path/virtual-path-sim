package com.virtualpath.sim.scenario;

/**
 * Raised when a scenario is created with an id that is already stored (HTTP 409).
 */
public class ScenarioAlreadyExistsException extends RuntimeException {

    private final String scenarioId;

    public ScenarioAlreadyExistsException(String scenarioId) {
        super("Scenario '" + scenarioId + "' already exists.");
        this.scenarioId = scenarioId;
    }

    public String getScenarioId() {
        return scenarioId;
    }
}
