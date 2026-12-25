package com.virtualpath.sim.scenario;

/**
 * Raised when a scenario id is not present in the store (HTTP 404).
 */
public class ScenarioNotFoundException extends RuntimeException {

    private final String scenarioId;

    public ScenarioNotFoundException(String scenarioId) {
        super("Scenario '" + scenarioId + "' was not found.");
        this.scenarioId = scenarioId;
    }

    public String getScenarioId() {
        return scenarioId;
    }
}
