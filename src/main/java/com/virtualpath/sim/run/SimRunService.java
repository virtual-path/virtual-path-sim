package com.virtualpath.sim.run;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.stereotype.Service;

import com.virtualpath.sim.common.UtcClock;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.ScenarioNotFoundException;
import com.virtualpath.sim.scenario.ScenarioStore;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.validation.ScenarioValidator;
import com.virtualpath.sim.validation.ValidationResult;

/**
 * Orchestrates synchronous simulation runs: validates the stored scenario with the deterministic
 * rule engine (rejecting scenarios with any error-severity violation), resolves seeds and detail,
 * replays every seed through the {@link RunSimulator}, aggregates the KPIs and persists the run
 * with its NDJSON event logs.
 *
 * <p>The individual steps ({@link #prepare(SimRunRequest)}, {@link #simulate(PreparedRun)} and
 * {@link #completedRecord(String, PreparedRun, SimulationOutcome, String)}) are shared with
 * {@link AsyncRunService} so async runs validate at submission time and execute identically.</p>
 */
@Service
public class SimRunService {

    private final ScenarioStore scenarioStore;
    private final ScenarioValidator scenarioValidator;
    private final RunStore runStore;
    private final RunSimulator simulator;

    public SimRunService(ScenarioStore scenarioStore, ScenarioValidator scenarioValidator, RunStore runStore,
            RunSimulator simulator) {
        this.scenarioStore = scenarioStore;
        this.scenarioValidator = scenarioValidator;
        this.runStore = runStore;
        this.simulator = simulator;
    }

    /**
     * Loads the stored scenario, runs the deterministic rule engine, resolves the seeds and the
     * detail level without executing the simulation.
     *
     * @throws ScenarioNotFoundException if the scenario is not stored (404)
     * @throws ScenarioInvalidException if the scenario has any error-severity rule violation (422)
     * @throws RunRequestException if the requested seeds are duplicated or missing (400)
     */
    public PreparedRun prepare(SimRunRequest request) {
        String scenarioId = request.scenarioId();
        Scenario scenario = scenarioStore.findById(scenarioId)
                .orElseThrow(() -> new ScenarioNotFoundException(scenarioId));

        ValidationResult validation = scenarioValidator.validate(scenario);
        if (!validation.valid()) {
            throw new ScenarioInvalidException(validation);
        }

        List<Integer> seeds = resolveSeeds(request.seeds(), scenario);
        SimulationDetail configured = scenario.simulation() == null ? null : scenario.simulation().detail();
        SimulationDetail detail = request.detail() != null ? request.detail()
                : configured != null ? configured : SimulationDetail.standard;
        return new PreparedRun(scenario, seeds, detail);
    }

    /**
     * Simulates every seed of a prepared run.
     */
    public SimulationOutcome simulate(PreparedRun prepared) {
        return simulator.simulate(prepared);
    }

    /**
     * Executes and persists a simulation run synchronously.
     *
     * @throws ScenarioNotFoundException if the scenario is not stored (404)
     * @throws ScenarioInvalidException if the scenario has any error-severity rule violation (422)
     * @throws RunRequestException if the requested seeds are duplicated (400)
     */
    public SimRunRecord createRun(SimRunRequest request) {
        PreparedRun prepared = prepare(request);
        SimulationOutcome outcome = simulate(prepared);
        String runId = runStore.newRunId();
        SimRunRecord record = completedRecord(runId, prepared, outcome, UtcClock.now());
        return runStore.create(record, outcome.eventsBySeed());
    }

    /**
     * Builds the persisted {@code COMPLETED} record (including event log references pointing at
     * {@code /api/v1/sim-runs/<runId>/events?seed=<seed>}) for a finished simulation.
     */
    public SimRunRecord completedRecord(String runId, PreparedRun prepared, SimulationOutcome outcome,
            String createdAt) {
        List<Integer> seeds = prepared.seeds();
        List<EventLogRef> refs = new ArrayList<>(seeds.size());
        for (int seed : seeds) {
            refs.add(new EventLogRef(
                    seed,
                    outcome.eventsBySeed().get(seed).size(),
                    FileRunStore.eventsFileName(seed),
                    "/api/v1/sim-runs/" + runId + "/events?seed=" + seed));
        }
        return new SimRunRecord(
                runId,
                prepared.scenario().scenarioId(),
                SimRunRecord.STATUS_COMPLETED,
                createdAt,
                prepared.detail(),
                seeds,
                outcome.kpis(),
                outcome.aggregate(),
                refs,
                null);
    }

    private static List<Integer> resolveSeeds(List<Integer> requested, Scenario scenario) {
        List<Integer> configured = scenario.simulation() == null || scenario.simulation().seeds() == null
                ? List.of()
                : scenario.simulation().seeds();
        if (requested == null) {
            if (configured.isEmpty()) {
                throw new RunRequestException("Scenario '" + scenario.scenarioId()
                        + "' defines no seeds; provide at least one seed in the request.");
            }
            return List.copyOf(configured);
        }
        if (requested.isEmpty()) {
            throw new RunRequestException("seeds must contain at least one seed when provided.");
        }
        LinkedHashSet<Integer> unique = new LinkedHashSet<>(requested);
        if (unique.size() != requested.size()) {
            throw new RunRequestException("seeds must not contain duplicate values.");
        }
        return List.copyOf(unique);
    }
}
