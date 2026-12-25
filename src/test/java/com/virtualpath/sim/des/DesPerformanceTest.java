package com.virtualpath.sim.des;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.virtualpath.sim.scenario.Connection;
import com.virtualpath.sim.scenario.ConnectionType;
import com.virtualpath.sim.scenario.Product;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.TestScenarios;

/**
 * Budget test: 50 stations x 500 orders x 8 h horizon, single-threaded.
 *
 * <p>Times the pure DES kernel (full event detail, i.e. the largest log) separately from NDJSON
 * serialisation. Asserts a robust bound of 5000 ms on the kernel run and logs the actual
 * timings, which are expected to stay well below 2000 ms.</p>
 */
class DesPerformanceTest {

    static Scenario largeScenario() {
        int stationCount = 50;
        int orderCount = 500;
        TestScenarios.ScenarioBuilder builder = TestScenarios.line("scn_perf_50x500")
                .name("50 stations x 500 orders performance scenario")
                .horizon(28800)
                .detail(SimulationDetail.full);
        String[] stationIds = new String[stationCount];
        List<Connection> connections = new ArrayList<>();
        for (int i = 0; i < stationCount; i++) {
            String id = String.format("st_%02d", i + 1);
            stationIds[i] = id;
            builder.station(TestScenarios.station(id)
                    .cycle(TestScenarios.triangular(1.5, 2.0, 2.5))
                    .setup(20.0)
                    .mtbf(i % 5 == 0 ? Double.valueOf(20000) : null)
                    .mttr(i % 5 == 0 ? Double.valueOf(60) : null)
                    .scrap(0.01)
                    .in(4)
                    .out(4));
            if (i + 1 < stationCount) {
                connections.add(new Connection(id, String.format("st_%02d", i + 2), ConnectionType.conveyor, 0.5));
            }
        }
        builder.product("p_A", stationIds);
        builder.product("p_B", stationIds);
        for (int i = 0; i < orderCount; i++) {
            builder.order(String.format("wo_%04d", i + 1), i % 2 == 0 ? "p_A" : "p_B", 2,
                    (double) i * 55.0, 28800.0, i % 7);
        }
        builder.connections(connections.toArray(new Connection[0]));
        builder.aisles();
        return builder.build();
    }

    @Test
    void fiftyStationsFiveHundredOrdersEightHoursRunsWithinBudget() throws Exception {
        Scenario scenario = largeScenario();
        DesKernel kernel = new DesKernel();

        // warm-up run (JIT) on a smaller seed-independent scale
        kernel.run(scenario, 0, SimulationDetail.minimal);

        long startKernel = System.nanoTime();
        SimulationResult result = kernel.run(scenario, 1, SimulationDetail.full);
        long kernelMillis = (System.nanoTime() - startKernel) / 1_000_000L;

        StringBuilder sink = new StringBuilder(1 << 20);
        long startNdjson = System.nanoTime();
        long bytes = 0L;
        int lines = 0;
        for (SimEvent event : result.events()) {
            sink.setLength(0);
            SimEventJson.appendLine(sink, event);
            bytes += sink.length() + 1;
            lines++;
        }
        long ndjsonMillis = (System.nanoTime() - startNdjson) / 1_000_000L;

        SimKpi kpi = result.kpi();
        System.out.printf(
                "[perf] 50 stations x 500 orders x 8h: kernel=%d ms, ndjson=%d ms, events=%d (%d lines, %.1f MB), throughput=%d, scrap=%d%n",
                kernelMillis, ndjsonMillis, kpi.eventCount(), lines, bytes / (1024.0 * 1024.0),
                kpi.throughputUnits(), kpi.scrapUnits());

        assertTrue(kpi.eventCount() > 10_000, "expected a substantial event log");
        assertTrue(kpi.throughputUnits() > 0, "expected units to complete within the horizon");
        assertTrue(kernelMillis < 5000L,
                "DES kernel exceeded the robust budget: " + kernelMillis + " ms (expected well under 2000 ms)");
        assertTrue(ndjsonMillis < 5000L, "NDJSON serialisation exceeded the budget: " + ndjsonMillis + " ms");
    }
}
