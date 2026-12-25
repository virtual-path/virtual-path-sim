package com.virtualpath.sim.scenario;

import java.util.List;
import java.util.Optional;

/**
 * Persistent store of Scenario v1 documents keyed by {@code scenarioId}.
 *
 * <p>Implementations must be safe for concurrent use by multiple HTTP request threads.</p>
 */
public interface ScenarioStore {

    /**
     * Stores a new scenario.
     *
     * @throws ScenarioAlreadyExistsException if a scenario with the same id is already stored
     * @throws ScenarioStorageException if the scenario cannot be persisted
     */
    Scenario create(Scenario scenario);

    /**
     * Replaces an existing scenario.
     *
     * @throws ScenarioNotFoundException if no scenario with the given id is stored
     * @throws ScenarioStorageException if the scenario cannot be persisted
     */
    Scenario update(Scenario scenario);

    /**
     * Finds a scenario by id.
     */
    Optional<Scenario> findById(String scenarioId);

    /**
     * Returns all stored scenarios ordered by {@code scenarioId}.
     */
    List<Scenario> findAll();

    boolean existsById(String scenarioId);
}
