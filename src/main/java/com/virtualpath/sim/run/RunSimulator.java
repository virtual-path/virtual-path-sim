package com.virtualpath.sim.run;

/**
 * Executes the DES kernel for every seed of a validated run. The default implementation is
 * {@link DesRunSimulator}; tests may replace it with a controlled implementation to exercise
 * async failure and queueing behaviour.
 */
@FunctionalInterface
public interface RunSimulator {

    /**
     * Simulates every seed of {@code prepared}.
     *
     * @throws RuntimeException when the simulation cannot be completed
     */
    SimulationOutcome simulate(PreparedRun prepared);
}
