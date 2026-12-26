package com.virtualpath.sim.plc;

import java.util.List;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Stateless facade over the PLC scenario simulator: runs arbitrary scenarios and serves the
 * bundled examples. Safe to call concurrently; each run uses its own memory image.
 */
@Service
public class PlcScenarioService {

    private final PlcRunner runner = new PlcRunner();
    private final PlcExamples examples;

    public PlcScenarioService(ObjectMapper objectMapper) {
        this.examples = PlcExamples.load(objectMapper);
    }

    /**
     * Validates and executes a scenario.
     *
     * @throws PlcScenarioException when the scenario is invalid or exceeds the trace limit
     */
    public PlcRunResult run(PlcScenario scenario) {
        return runner.run(scenario);
    }

    /** Lists the built-in examples. */
    public List<PlcExampleSummary> examples() {
        return examples.summaries();
    }

    /**
     * Returns one built-in example.
     *
     * @throws PlcExampleNotFoundException when the id is unknown
     */
    public PlcScenario example(String exampleId) {
        return examples.get(exampleId);
    }
}
