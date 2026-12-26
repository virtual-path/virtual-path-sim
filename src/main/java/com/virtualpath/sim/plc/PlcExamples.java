package com.virtualpath.sim.plc;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Built-in PLC scenario examples loaded from {@code classpath:plc/examples/*.json}. Every
 * example is validated at load time so a broken resource fails application start-up.
 */
public final class PlcExamples {

    private static final String RESOURCE_DIR = "plc/examples/";
    private static final List<String> FILES = List.of(
            "start-stop-self-hold.json",
            "counter-batch.json",
            "vision-recipe-handshake.json",
            "cylinder-vision-sort.json",
            "closed-loop-cylinder-sort.json",
            "closed-loop-conveyor-count.json");

    private final Map<String, PlcScenario> scenarios;

    private PlcExamples(Map<String, PlcScenario> scenarios) {
        this.scenarios = scenarios;
    }

    /**
     * Loads and validates the built-in examples with the supplied mapper.
     *
     * @throws IllegalStateException when a bundled example is missing, unreadable or invalid
     */
    public static PlcExamples load(ObjectMapper mapper) {
        Map<String, PlcScenario> loaded = new LinkedHashMap<>();
        for (String file : FILES) {
            String id = file.substring(0, file.length() - ".json".length());
            ClassPathResource resource = new ClassPathResource(RESOURCE_DIR + file);
            try (InputStream in = resource.getInputStream()) {
                PlcScenario scenario = mapper.readValue(in, PlcScenario.class);
                PlcValidator.requireValid(scenario);
                loaded.put(id, scenario);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to read built-in PLC example " + file + ".", ex);
            } catch (PlcScenarioException ex) {
                throw new IllegalStateException(
                        "Built-in PLC example " + file + " is invalid: " + ex.details(), ex);
            }
        }
        return new PlcExamples(Collections.unmodifiableMap(loaded));
    }

    /** Example ids in listing order. */
    public List<String> ids() {
        return List.copyOf(scenarios.keySet());
    }

    /** Listing summaries in bundled order. */
    public List<PlcExampleSummary> summaries() {
        List<PlcExampleSummary> summaries = new ArrayList<>(scenarios.size());
        for (Map.Entry<String, PlcScenario> entry : scenarios.entrySet()) {
            PlcScenario scenario = entry.getValue();
            long scanCycleMs = scenario.scanCycleMs() != null
                    ? scenario.scanCycleMs()
                    : PlcValidator.DEFAULT_SCAN_CYCLE_MS;
            int eventCount = scenario.events() == null ? 0 : scenario.events().size();
            summaries.add(new PlcExampleSummary(
                    entry.getKey(),
                    scenario.name(),
                    scenario.description(),
                    scenario.durationMs(),
                    scanCycleMs,
                    scenario.program().rungs().size(),
                    eventCount));
        }
        return List.copyOf(summaries);
    }

    /**
     * Returns one bundled example.
     *
     * @throws PlcExampleNotFoundException when the id is unknown
     */
    public PlcScenario get(String exampleId) {
        PlcScenario scenario = scenarios.get(exampleId);
        if (scenario == null) {
            throw new PlcExampleNotFoundException(exampleId);
        }
        return scenario;
    }
}
