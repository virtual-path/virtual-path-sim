package com.virtualpath.sim.run;

import java.util.List;

import com.virtualpath.sim.scenario.SimulationDetail;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body of {@code POST /api/v1/sim-runs}.
 *
 * @param scenarioId stored scenario to simulate (required)
 * @param seeds optional replication seeds; defaults to {@code scenario.simulation.seeds} when
 *              omitted. When present it must be non-empty, unique and non-negative.
 * @param detail optional event log detail level; defaults to {@code scenario.simulation.detail}
 *               when omitted
 * @param async optional opt-in asynchronous execution flag (default {@code false}); the query
 *              parameter {@code async} takes precedence over this field when both are supplied
 */
public record SimRunRequest(
        @NotBlank String scenarioId,
        @Size(min = 1) List<@NotNull @Min(0) Integer> seeds,
        SimulationDetail detail,
        Boolean async) {

    /**
     * Backwards-compatible constructor for requests that do not specify {@code async}.
     */
    public SimRunRequest(String scenarioId, List<Integer> seeds, SimulationDetail detail) {
        this(scenarioId, seeds, detail, null);
    }
}
