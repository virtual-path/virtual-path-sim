package com.virtualpath.sim.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.virtualpath.sim.common.UtcClock;
import com.virtualpath.sim.des.DesKernel;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.des.SimulationResult;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.ScenarioNotFoundException;
import com.virtualpath.sim.scenario.ScenarioStore;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.validation.ScenarioValidator;
import com.virtualpath.sim.validation.ValidationResult;

/**
 * Orchestrates synchronous simulation runs: validates the stored scenario with the deterministic
 * rule engine (rejecting scenarios with any error-severity violation), replays every seed through
 * the {@link DesKernel}, aggregates the KPIs and persists the run with its NDJSON event logs.
 */
@Service
public class SimRunService {

    private final ScenarioStore scenarioStore;
    private final ScenarioValidator scenarioValidator;
    private final RunStore runStore;
    private final DesKernel kernel = new DesKernel();

    public SimRunService(ScenarioStore scenarioStore, ScenarioValidator scenarioValidator, RunStore runStore) {
        this.scenarioStore = scenarioStore;
        this.scenarioValidator = scenarioValidator;
        this.runStore = runStore;
    }

    /**
     * Executes and persists a simulation run.
     *
     * @throws ScenarioNotFoundException if the scenario is not stored (404)
     * @throws ScenarioInvalidException if the scenario has any error-severity rule violation (422)
     * @throws RunRequestException if the requested seeds are duplicated (400)
     */
    public SimRunRecord createRun(SimRunRequest request) {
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

        List<SimKpi> kpis = new ArrayList<>(seeds.size());
        Map<Integer, List<SimEvent>> eventsBySeed = new LinkedHashMap<>();
        for (int seed : seeds) {
            SimulationResult result = kernel.run(scenario, seed, detail);
            kpis.add(result.kpi());
            eventsBySeed.put(seed, result.events());
        }
        KpiAggregate aggregate = KpiAggregator.aggregate(kpis);

        String runId = runStore.newRunId();
        List<EventLogRef> refs = new ArrayList<>(seeds.size());
        for (int seed : seeds) {
            refs.add(new EventLogRef(
                    seed,
                    eventsBySeed.get(seed).size(),
                    FileRunStore.eventsFileName(seed),
                    "/api/v1/sim-runs/" + runId + "/events?seed=" + seed));
        }
        SimRunRecord record = new SimRunRecord(
                runId,
                scenario.scenarioId(),
                SimRunRecord.STATUS_COMPLETED,
                UtcClock.now(),
                detail,
                seeds,
                kpis,
                aggregate,
                refs);
        return runStore.create(record, eventsBySeed);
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
