package com.virtualpath.sim.run;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.virtualpath.sim.des.SimEvent;

/**
 * File-backed persistence of simulation runs and their NDJSON event logs.
 */
public interface RunStore {

    /**
     * Generates a new unique run id ({@code run_<16 hex>}).
     */
    String newRunId();

    /**
     * Persists the run record ({@code <runId>/run.json}) together with the NDJSON event logs
     * ({@code <runId>/events-<seed>.ndjson}). The run becomes visible to readers only after all
     * files have been written.
     */
    SimRunRecord create(SimRunRecord record, Map<Integer, List<SimEvent>> eventsBySeed);

    /**
     * Finds a run by id.
     */
    Optional<SimRunRecord> findById(String runId);

    /**
     * All runs, newest first (createdAt descending, then runId descending).
     */
    List<SimRunRecord> findAll();

    /**
     * Runs of one scenario, newest first.
     */
    List<SimRunRecord> findByScenarioId(String scenarioId);

    /**
     * Resolves the NDJSON event log file of one seed; empty when the run or seed is unknown or
     * the file is missing.
     */
    Optional<Path> eventLogFile(String runId, int seed);

    /**
     * Directory holding the run directories (absolute, normalized).
     */
    Path getDirectory();
}
