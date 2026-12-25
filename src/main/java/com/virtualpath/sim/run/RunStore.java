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
     * Persists a new pending ({@code QUEUED}) run record without event logs, used when an async
     * run is accepted. The run becomes visible to readers only after {@code run.json} has been
     * written.
     *
     * <p>The default implementation delegates to {@link #create(SimRunRecord, Map)} with no
     * event logs; stores that require event lists for {@code create} must override this.</p>
     */
    default SimRunRecord createPending(SimRunRecord record) {
        return create(record, Map.of());
    }

    /**
     * Replaces an existing run record in place (status transitions {@code QUEUED -> RUNNING ->
     * COMPLETED/FAILED}); event logs on disk are left untouched. The in-memory view is updated
     * only after {@code run.json} has been replaced atomically.
     *
     * <p>Stores that do not support in-place updates throw {@link UnsupportedOperationException}.</p>
     */
    default SimRunRecord update(SimRunRecord record) {
        throw new UnsupportedOperationException(
                getClass().getSimpleName() + " does not support updating simulation run records.");
    }

    /**
     * Publishes the finished record of an existing (pending or running) run together with its
     * NDJSON event logs: every event file is written first, then {@code run.json} is replaced
     * atomically and the run becomes {@code COMPLETED} for readers.
     *
     * <p>The default implementation only updates the record (without persisting event logs) and
     * exists for stores that do not support async runs.</p>
     */
    default SimRunRecord complete(SimRunRecord record, Map<Integer, List<SimEvent>> eventsBySeed) {
        return update(record);
    }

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
