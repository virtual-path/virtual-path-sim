package com.virtualpath.sim.run;

import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.virtualpath.sim.common.UtcClock;

/**
 * Opt-in asynchronous simulation runs ({@code POST /api/v1/sim-runs?async=true} or body
 * {@code "async": true}).
 *
 * <p>Submission is validated synchronously with exactly the same rules as a synchronous run
 * (unknown scenario -> 404, rule violations -> 422, invalid seeds -> 400). The accepted run is
 * persisted as {@code QUEUED} before the 202 response is returned, then executed on the bounded
 * {@link AsyncRunExecutor}: the worker updates the record to {@code RUNNING}, simulates every
 * seed and publishes the event logs together with the {@code COMPLETED} record, or records
 * {@code FAILED} with an error message. When the executor queue is full the run is rejected with
 * 503 {@code RUN_QUEUE_FULL} and recorded as {@code FAILED}.</p>
 */
@Service
public class AsyncRunService {

    private static final Logger log = LoggerFactory.getLogger(AsyncRunService.class);

    /** Error message stored when the executor queue is full. */
    public static final String REJECTED_ERROR =
            "Async run was rejected because the background executor queue is full.";

    private static final int MAX_ERROR_LENGTH = 1000;

    private final SimRunService simRunService;
    private final RunStore runStore;
    private final AsyncRunExecutor executor;

    public AsyncRunService(SimRunService simRunService, RunStore runStore, AsyncRunExecutor executor) {
        this.simRunService = simRunService;
        this.runStore = runStore;
        this.executor = executor;
    }

    /**
     * Validates the request, persists a {@code QUEUED} run record and schedules its execution.
     *
     * @return the persisted {@code QUEUED} record
     * @throws com.virtualpath.sim.scenario.ScenarioNotFoundException if the scenario is unknown (404)
     * @throws ScenarioInvalidException if the scenario has error-severity rule violations (422)
     * @throws RunRequestException if the seeds are invalid (400)
     * @throws RunQueueFullException if the executor queue is full (503)
     */
    public SimRunRecord submit(SimRunRequest request) {
        PreparedRun prepared = simRunService.prepare(request);
        String runId = runStore.newRunId();
        SimRunRecord queued = new SimRunRecord(
                runId,
                prepared.scenario().scenarioId(),
                SimRunRecord.STATUS_QUEUED,
                UtcClock.now(),
                prepared.detail(),
                prepared.seeds(),
                List.of(),
                null,
                List.of(),
                null);
        runStore.createPending(queued);
        try {
            executor.execute(() -> execute(queued, prepared));
        } catch (RejectedExecutionException ex) {
            log.warn("Async simulation run {} was rejected: background executor queue is full", runId);
            SimRunRecord failed = new SimRunRecord(
                    runId,
                    queued.scenarioId(),
                    SimRunRecord.STATUS_FAILED,
                    queued.createdAt(),
                    queued.detail(),
                    queued.seeds(),
                    List.of(),
                    null,
                    List.of(),
                    REJECTED_ERROR);
            try {
                runStore.update(failed);
            } catch (RuntimeException updateFailure) {
                log.error("Could not mark rejected async run {} as FAILED", runId, updateFailure);
            }
            throw new RunQueueFullException(runId);
        }
        return queued;
    }

    /**
     * Worker body: {@code QUEUED -> RUNNING -> COMPLETED} (event logs published) or
     * {@code QUEUED/RUNNING -> FAILED} with the failure message. Never throws.
     */
    void execute(SimRunRecord queued, PreparedRun prepared) {
        String runId = queued.runId();
        try {
            SimRunRecord running = new SimRunRecord(
                    runId,
                    queued.scenarioId(),
                    SimRunRecord.STATUS_RUNNING,
                    queued.createdAt(),
                    queued.detail(),
                    queued.seeds(),
                    List.of(),
                    null,
                    List.of(),
                    null);
            runStore.update(running);
            SimulationOutcome outcome = simRunService.simulate(prepared);
            SimRunRecord completed = simRunService.completedRecord(runId, prepared, outcome, queued.createdAt());
            runStore.complete(completed, outcome.eventsBySeed());
            log.debug("Async simulation run {} completed", runId);
        } catch (Exception failure) {
            log.error("Async simulation run {} failed: {}", runId, failure.getMessage(), failure);
            SimRunRecord failed = new SimRunRecord(
                    runId,
                    queued.scenarioId(),
                    SimRunRecord.STATUS_FAILED,
                    queued.createdAt(),
                    queued.detail(),
                    queued.seeds(),
                    List.of(),
                    null,
                    List.of(),
                    failureMessage(failure));
            try {
                runStore.update(failed);
            } catch (RuntimeException updateFailure) {
                log.error("Could not persist FAILED status for async run {}", runId, updateFailure);
            }
        }
    }

    static String failureMessage(Throwable failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) {
            message = failure.getClass().getSimpleName();
        }
        message = message.strip();
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH) + "...";
    }
}
