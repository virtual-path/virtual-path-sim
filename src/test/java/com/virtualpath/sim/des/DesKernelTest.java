package com.virtualpath.sim.des;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.scenario.Connection;
import com.virtualpath.sim.scenario.ConnectionType;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.ShiftBreak;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;
import com.virtualpath.sim.support.TestScenarios;

class DesKernelTest {

    private static final DesKernel KERNEL = new DesKernel();
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------------ helpers

    private static Scenario example(String file) {
        return ScenarioTestFiles.toScenario(ScenarioTestFiles.example(file));
    }

    private static StationKpi station(SimKpi kpi, String stationId) {
        return kpi.stations().stream()
                .filter(s -> s.stationId().equals(stationId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No KPI for station " + stationId));
    }

    private static List<SimEvent> events(SimulationResult result, String type) {
        return result.events().stream().filter(e -> e.type().equals(type)).toList();
    }

    private static List<SimEvent> events(SimulationResult result, String type, String entityId) {
        return result.events().stream()
                .filter(e -> e.type().equals(type) && e.entityId().equals(entityId))
                .toList();
    }

    private static List<SimEvent> stationEvents(SimulationResult result, String type, String stationId) {
        return result.events().stream()
                .filter(e -> e.type().equals(type) && stationId.equals(e.stationId()))
                .toList();
    }

    private static List<String> lines(SimulationResult result) {
        List<String> lines = new ArrayList<>(result.events().size());
        for (SimEvent event : result.events()) {
            lines.add(SimEventJson.toLine(event));
        }
        return lines;
    }

    private static void assertFractionsConsistent(SimKpi kpi) {
        for (StationKpi s : kpi.stations()) {
            double sum = s.processingFraction() + s.setupFraction() + s.blockedFraction()
                    + s.starvedFraction() + s.downFraction() + s.idleFraction();
            assertEquals(1.0, sum, 1e-9, "fractions must sum to 1 for " + s.stationId());
            assertEquals(s.processingFraction() + s.setupFraction(), s.utilization(), 1e-12);
            assertEquals(s.availability() * s.performance() * s.quality(), s.oee(), 1e-12);
            assertTrue(s.idleSec() >= -EPS, "idle seconds must be non-negative");
            assertTrue(s.processingSec() >= -EPS && s.setupSec() >= -EPS && s.blockedSec() >= -EPS
                    && s.starvedSec() >= -EPS && s.downSec() >= -EPS);
        }
    }

    // ------------------------------------------------------------------ examples / determinism

    @Test
    void inspectionExampleProducesExpectedKpis() {
        Scenario scenario = example("scenario-inspection-line.json");
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        SimKpi kpi = result.kpi();

        assertEquals("scn_inspection_line", kpi.scenarioId());
        assertEquals(1, kpi.seed());
        assertEquals(SimulationDetail.standard, kpi.detail());
        assertEquals(28800.0, kpi.horizonSec(), 0.0);
        assertEquals(1800.0, kpi.warmupSec(), 0.0);

        // wo_001 (120 units) completes before the 1800 s warm-up; wo_002 (80 units, released at
        // 12000 s) completes well before the horizon, so all 80 units land in the KPI window.
        assertEquals(80, kpi.throughputUnits());
        assertEquals(1, kpi.ordersCompleted());
        assertEquals(1, kpi.ordersOnTime());
        assertEquals(1.0, kpi.onTimeRate(), 0.0);
        assertEquals(0, kpi.scrapUnits());
        assertTrue(kpi.leadTimeAvgSec() > 400.0 && kpi.leadTimeAvgSec() < 700.0,
                "lead time avg " + kpi.leadTimeAvgSec());
        assertTrue(kpi.leadTimeP95Sec() >= kpi.leadTimeAvgSec());
        assertTrue(kpi.leadTimeP95Sec() <= 15000.0);
        assertTrue(kpi.warnings().isEmpty(), () -> "unexpected warnings " + kpi.warnings());
        assertEquals(result.events().size(), kpi.eventCount());
        assertEquals(4, kpi.stations().size());
        assertFractionsConsistent(kpi);

        double available = 28800.0 - 1800.0 - 600.0; // warm-up excluded, 600 s break
        for (StationKpi s : kpi.stations()) {
            assertEquals(available, s.availableSec(), 1e-6, s.stationId());
            assertEquals(80, s.completedUnits(), s.stationId());
            assertEquals(0, s.scrapUnits(), s.stationId());
        }

        StationKpi st10 = station(kpi, "st_10");
        assertEquals(640.0, st10.processingSec(), 1e-6); // 80 units * 8 s
        assertEquals(640.0 / available, st10.processingFraction(), 1e-12);
        assertEquals(640.0 / available, st10.utilization(), 1e-12);
        assertEquals(0.0, st10.setupSec(), 1e-12);
        assertEquals(1.0, st10.availability(), 0.0);
        assertEquals(1.0, st10.quality(), 0.0);
        assertEquals(8.0 * 80 / available, st10.performance(), 1e-12);
        assertEquals(8.0 * 80 / available, st10.oee(), 1e-12);
        // From the end of warm-up (1800 s) until wo_002 is released (12000 s) st_10 is free
        // while 80 visits of wo_002 are still pending -> starved for 10200 s.
        assertEquals(10200.0, st10.starvedSec(), 1e-6);
        assertEquals(0.0, st10.blockedSec(), 1e-6);
        assertEquals(available - 640.0 - 10200.0, st10.idleSec(), 1e-6);

        StationKpi st20 = station(kpi, "st_20");
        assertEquals(1.0, st20.quality(), 0.0);

        StationKpi st40 = station(kpi, "st_40");
        assertEquals(12.0, st40.performance() * available / 80.0, 2.5,
                "normal(12,2,8,20) mean must be close to 12");
        assertTrue(st40.utilization() > 0.03 && st40.utilization() < 0.045, "st_40 util " + st40.utilization());
        assertEquals(0.0, st40.blockedSec(), 1e-6);
        assertTrue(st40.starvedSec() >= 10200.0 - 1e-6, "st_40 starved " + st40.starvedSec());

        // Bottleneck ranking: st_40 has the largest cycle time per unit (12 s) and the highest utilization.
        assertEquals("st_40", kpi.bottlenecks().get(0).stationId());
        assertEquals(4, kpi.bottlenecks().size());
        for (int i = 0; i < kpi.bottlenecks().size(); i++) {
            assertEquals(i + 1, kpi.bottlenecks().get(i).rank());
        }
        assertEquals(st40.utilization(), kpi.bottlenecks().get(0).utilization(), 0.0);
        assertEquals(st40.utilization(), kpi.maximumUtilization(), 0.0);
        double meanUtil = kpi.stations().stream().mapToDouble(StationKpi::utilization).average().orElseThrow();
        assertEquals(meanUtil, kpi.averageUtilization(), 1e-12);
    }

    @Test
    void shippingMoreUnitsThanWarmupWindowShowsTrueBottleneckFirst() {
        // Without warm-up, st_10 (8 s/unit) limits the 120-unit first order in the full window.
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ((ObjectNode) node.get("simulation")).put("warmup", 0);
        Scenario zeroWarmup = ScenarioTestFiles.toScenario(node);

        SimKpi kpi = KERNEL.run(zeroWarmup, 1, SimulationDetail.standard).kpi();
        assertEquals(2, kpi.ordersCompleted());
        assertEquals(2, kpi.ordersOnTime());
        assertEquals(1.0, kpi.onTimeRate(), 0.0);
        int maxCompleted = kpi.stations().stream().mapToInt(StationKpi::completedUnits).max().orElse(0);
        assertTrue(kpi.throughputUnits() > 150, "throughput " + kpi.throughputUnits());
        assertTrue(maxCompleted >= kpi.throughputUnits());
    }

    @Test
    void sameSeedReproducesIdenticalKpisAndEventLog() {
        for (String file : List.of("scenario-inspection-line.json", "scenario-machining.json",
                "scenario-palletizing.json")) {
            Scenario scenario = example(file);
            int seed = scenario.simulation().seeds().get(0);
            SimulationResult first = KERNEL.run(scenario, seed, SimulationDetail.full);
            SimulationResult second = KERNEL.run(scenario, seed, SimulationDetail.full);
            assertEquals(first.kpi(), second.kpi(), file);
            assertEquals(lines(first), lines(second), file);
            // default detail comes from simulation.detail when not overridden
            SimulationResult implicit = KERNEL.run(scenario, seed);
            assertEquals(scenario.simulation().detail(), implicit.kpi().detail());
            assertEquals(SimEventJson.toLine(new SimEvent(1.5, "shift.change", "shift_1", "shift", null, null, null, null, null)),
                    "{\"t\":1.5,\"type\":\"shift.change\",\"entityId\":\"shift_1\",\"entityType\":\"shift\"}");
        }
    }

    @Test
    void differentSeedsVaryOutcomesForNonConstantDistributions() {
        Scenario scenario = example("scenario-inspection-line.json");
        SimulationResult seed1 = KERNEL.run(scenario, 1, SimulationDetail.standard);
        SimulationResult seed2 = KERNEL.run(scenario, 2, SimulationDetail.standard);
        SimulationResult seed3 = KERNEL.run(scenario, 3, SimulationDetail.standard);

        Set<Double> leadTimes = new HashSet<>(List.of(seed1.kpi().leadTimeAvgSec(),
                seed2.kpi().leadTimeAvgSec(), seed3.kpi().leadTimeAvgSec()));
        assertEquals(3, leadTimes.size(), "lead time averages should differ across seeds");
        assertNotEquals(lines(seed1), lines(seed2));
        assertNotEquals(lines(seed2), lines(seed3));

        // A constant-only scenario must yield identical KPIs for every seed (no random draws used).
        Scenario deterministic = TestScenarios.line("scn_constant")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 10)
                .build();
        SimulationResult c1 = KERNEL.run(deterministic, 1, SimulationDetail.full);
        SimulationResult c2 = KERNEL.run(deterministic, 2, SimulationDetail.full);
        assertEquals(c1.events().stream().map(SimEventJson::toLine).toList(),
                c2.events().stream().map(SimEventJson::toLine).toList());
        assertEquals(c1.kpi().throughputUnits(), c2.kpi().throughputUnits());
        assertEquals(c1.kpi().leadTimeAvgSec(), c2.kpi().leadTimeAvgSec(), 0.0);
        assertEquals(10, c1.kpi().throughputUnits());
        assertEquals(27.5, c1.kpi().leadTimeAvgSec(), 1e-9); // completions at 5, 10, ..., 50
    }

    @Test
    void stationStateFractionsAreConsistentForAllExamplesAndSeeds() {
        for (String file : List.of("scenario-inspection-line.json", "scenario-machining.json",
                "scenario-palletizing.json")) {
            Scenario scenario = example(file);
            for (int seed : scenario.simulation().seeds()) {
                SimKpi kpi = KERNEL.run(scenario, seed, SimulationDetail.standard).kpi();
                assertFractionsConsistent(kpi);
                double max = 0.0;
                for (StationKpi s : kpi.stations()) {
                    assertTrue(s.utilization() >= 0.0 && s.utilization() <= 1.0 + EPS, s.stationId());
                    max = Math.max(max, s.utilization());
                }
                assertEquals(max, kpi.maximumUtilization(), 0.0);
                List<BottleneckRank> ranks = kpi.bottlenecks();
                assertEquals(kpi.stations().size(), ranks.size());
                for (int i = 0; i + 1 < ranks.size(); i++) {
                    BottleneckRank a = ranks.get(i);
                    BottleneckRank b = ranks.get(i + 1);
                    assertTrue(a.utilization() > b.utilization()
                            || (a.utilization() == b.utilization()
                                    && a.stationId().compareTo(b.stationId()) < 0),
                            "bottleneck order " + file + " seed " + seed);
                }
                // standard detail logs all non-buffer events
                assertTrue(eventsResult(kpi, scenario, seed).stream()
                        .noneMatch(e -> e.type().equals(SimEvent.BUFFER_PUSH) || e.type().equals(SimEvent.BUFFER_POP)));
            }
        }
    }

    private static List<SimEvent> eventsResult(SimKpi kpi, Scenario scenario, int seed) {
        return KERNEL.run(scenario, seed, kpi.detail()).events();
    }

    @Test
    void machiningExampleUsesSetupScrapAndFailures() {
        Scenario scenario = example("scenario-machining.json");
        SimKpi kpi = KERNEL.run(scenario, 101, SimulationDetail.full).kpi();
        assertFractionsConsistent(kpi);
        StationKpi st10 = station(kpi, "st_10");
        StationKpi st20 = station(kpi, "st_20");
        // two product changes at 420 s and 600 s setup
        assertEquals(840.0, st10.setupSec(), 1e-6);
        assertEquals(1200.0, st20.setupSec(), 1e-6);
        assertEquals(840.0 / st10.availableSec(), st10.setupFraction(), 1e-12);
        assertTrue(kpi.scrapUnits() > 0, "expected scrap from lognormal/triangular scrap rates");
        assertEquals(kpi.scrapUnits(), kpi.stations().stream().mapToInt(StationKpi::scrapUnits).sum());
        assertTrue(st10.downSec() > 0.0 || st20.downSec() > 0.0, "expected at least one failure");
        assertEquals(3, kpi.ordersCompleted());
        assertTrue(kpi.throughputUnits() > 150);
    }

    // ------------------------------------------------------------------ shifts & breaks

    @Test
    void processingPausesDuringBreakAndResumesAfterIt() {
        Scenario scenario = TestScenarios.line("scn_break")
                .horizon(100)
                .shift("shift_day", 0, 100, new ShiftBreak(30.0, 40.0))
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(8)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 6)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();

        List<Double> finishes = events(result, SimEvent.JOB_FINISH).stream().map(SimEvent::t).toList();
        // Without the break: 8, 16, 24, 32, 40, 48. Job 4 is paused at 30 s with 2 s left.
        assertEquals(List.of(8.0, 16.0, 24.0, 42.0, 50.0, 58.0), finishes);

        List<SimEvent> states = events(result, SimEvent.MACHINE_STATE, "st_1");
        SimEvent paused = states.stream().filter(e -> e.t() == 30.0).findFirst().orElseThrow();
        assertEquals("idle", paused.state());
        assertEquals("off_shift", paused.data().get("reason"));
        SimEvent resumed = states.stream().filter(e -> e.t() == 40.0).findFirst().orElseThrow();
        assertEquals("processing", resumed.state());
        assertEquals("wo_1", resumed.orderId());

        List<SimEvent> shiftChanges = events(result, SimEvent.SHIFT_CHANGE, "shift_day");
        assertEquals(List.of(0.0, 30.0, 40.0), shiftChanges.stream().map(SimEvent::t).toList());
        assertEquals(List.of("on", "off", "on"), shiftChanges.stream().map(e -> e.data().get("state")).toList());

        StationKpi st = station(kpi, "st_1");
        assertEquals(90.0, st.availableSec(), 1e-9); // 100 - 10 s break
        assertEquals(48.0, st.processingSec(), 1e-9); // 6 * 8 s, break excluded
        assertEquals(48.0 / 90.0, st.processingFraction(), 1e-12);
        assertEquals(42.0 / 90.0, st.idleFraction(), 1e-12);
        assertEquals(0.0, st.starvedSec(), 1e-9);
        assertEquals(6, kpi.throughputUnits());
        assertEquals(33.0, kpi.leadTimeAvgSec(), 1e-9); // mean of 8, 16, 24, 42, 50, 58
    }

    @Test
    void offShiftGapPausesProcessingWithoutConsumingCycleTime() {
        Scenario scenario = TestScenarios.line("scn_two_shifts")
                .horizon(200)
                .shifts(
                        new com.virtualpath.sim.scenario.Shift("shift_a", "A", 0.0, 50.0, null),
                        new com.virtualpath.sim.scenario.Shift("shift_b", "B", 100.0, 200.0, null))
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(70)).in(5).out(5))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 1)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        List<SimEvent> finishes = events(result, SimEvent.JOB_FINISH);
        assertEquals(1, finishes.size());
        assertEquals(120.0, finishes.get(0).t(), 1e-9); // 50 s worked, 50 s gap, 20 s remainder
        assertEquals(0.0, events(result, SimEvent.JOB_START).get(0).t(), 0.0); // started at 0
        StationKpi st = station(result.kpi(), "st_1");
        assertEquals(150.0, st.availableSec(), 1e-9);
        assertEquals(70.0, st.processingSec(), 1e-9);
        assertEquals(80.0, st.idleSec(), 1e-9);
        assertEquals(1, result.kpi().ordersCompleted());
        assertEquals(1.0, result.kpi().onTimeRate(), 0.0);
        assertEquals(120.0, events(result, SimEvent.ORDER_DONE).get(0).t(), 1e-9);
    }

    @Test
    void jobsReleasedDuringBreakWaitUntilShiftResumes() {
        Scenario scenario = TestScenarios.line("scn_release_in_break")
                .horizon(100)
                .shift("shift_day", 0, 100, new ShiftBreak(10.0, 30.0))
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(5).out(5))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 1, 15.0, null, null)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        assertEquals(List.of(0.0, 10.0, 30.0), events(result, SimEvent.SHIFT_CHANGE).stream().map(SimEvent::t).toList());
        assertEquals(List.of(15.0, 30.0, 35.0), List.of(
                events(result, SimEvent.JOB_ARRIVE).get(0).t(),
                events(result, SimEvent.JOB_START).get(0).t(),
                events(result, SimEvent.JOB_FINISH).get(0).t()));
        assertEquals(1, result.kpi().throughputUnits());
        // st_1 was starved during on-shift time 0..10 while a pending visit existed; the break
        // 10..30 is excluded from available time; processing 30..35; idle 35..100.
        StationKpi st = station(result.kpi(), "st_1");
        assertEquals(80.0, st.availableSec(), 1e-9);
        assertEquals(10.0, st.starvedSec(), 1e-9);
        assertEquals(5.0, st.processingSec(), 1e-9);
        assertEquals(65.0, st.idleSec(), 1e-9);
    }

    // ------------------------------------------------------------------ failures

    private static Scenario failureScenario(Double mtbf, Double mttr) {
        return TestScenarios.line("scn_failure")
                .horizon(1000)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(10)).mtbf(mtbf).mttr(mttr)
                        .in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 10)
                .build();
    }

    @Test
    void failuresCauseDownTimeAndReduceAvailability() {
        Scenario withFailures = failureScenario(100.0, 7.0);
        SimulationResult failing = null;
        int failingSeed = -1;
        for (int seed = 1; seed <= 50; seed++) {
            SimulationResult candidate = KERNEL.run(withFailures, seed, SimulationDetail.full);
            if (station(candidate.kpi(), "st_1").downSec() > 0.0) {
                failing = candidate;
                failingSeed = seed;
                break;
            }
        }
        assertNotNull(failing, "expected at least one failure within 50 seeds for mtbf=100 s over 100 s of work");

        SimKpi kpi = failing.kpi();
        StationKpi st = station(kpi, "st_1");
        assertTrue(st.downSec() > 0.0);
        double repairs = st.downSec() / 7.0;
        assertEquals(Math.rint(repairs), repairs, 1e-6, "down time must be a whole number of 7 s repairs");
        assertTrue(repairs >= 1.0);
        assertEquals(1000.0, st.availableSec(), 1e-9);
        assertEquals(10.0 * 10, st.processingSec(), 1e-6);
        assertEquals(1.0 - st.downFraction(), st.availability(), 1e-12);
        assertTrue(st.availability() < 1.0);
        assertTrue(st.oee() < 1.0);
        assertEquals(10, st.completedUnits());
        assertEquals(10, kpi.throughputUnits());
        // With failures the last completion happens later than the failure-free 100 s.
        double lastFinish = events(failing, SimEvent.JOB_FINISH).stream().mapToDouble(SimEvent::t).max().orElseThrow();
        assertEquals(100.0 + st.downSec(), lastFinish, 1e-6);

        List<SimEvent> states = events(failing, SimEvent.MACHINE_STATE, "st_1");
        List<SimEvent> downs = states.stream().filter(e -> "down".equals(e.state())).toList();
        assertEquals((int) repairs, downs.size());
        for (SimEvent down : downs) {
            assertEquals("failure", down.data().get("reason"));
            SimEvent repaired = states.stream()
                    .filter(e -> e.t() >= down.t() + 7.0 - EPS && e.t() < down.t() + 7.0 + 1.0
                            && "processing".equals(e.state()) && "repaired".equals(e.data().get("reason")))
                    .findFirst().orElseThrow(() -> new AssertionError("missing repaired event after " + down));
            assertEquals(down.t() + 7.0, repaired.t(), 1e-6);
        }
        // minimal detail only logs down transitions of machine.state
        SimulationResult minimal = KERNEL.run(withFailures, failingSeed, SimulationDetail.minimal);
        List<SimEvent> minimalMachine = events(minimal, SimEvent.MACHINE_STATE);
        assertEquals(downs.size(), minimalMachine.size());
        assertTrue(minimalMachine.stream().allMatch(e -> "down".equals(e.state())));
        assertEquals(st.downSec(), station(minimal.kpi(), "st_1").downSec(), 1e-9);

        // Without mtbf there is no downtime at all.
        SimulationResult healthy = KERNEL.run(failureScenario(null, null), failingSeed, SimulationDetail.full);
        StationKpi healthySt = station(healthy.kpi(), "st_1");
        assertEquals(0.0, healthySt.downSec(), 0.0);
        assertEquals(1.0, healthySt.availability(), 0.0);
        assertTrue(events(healthy, SimEvent.MACHINE_STATE).stream().noneMatch(e -> "down".equals(e.state())));
        assertEquals(100.0, events(healthy, SimEvent.JOB_FINISH).stream().mapToDouble(SimEvent::t).max().orElseThrow(), 0.0);
    }

    @Test
    void mtbfWithoutMttrDisablesFailuresWithAWarning() {
        Scenario scenario = failureScenario(1.0, null);
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        StationKpi st = station(result.kpi(), "st_1");
        assertEquals(0.0, st.downSec(), 0.0);
        assertEquals(1.0, st.availability(), 0.0);
        assertEquals(100.0, events(result, SimEvent.JOB_FINISH).stream().mapToDouble(SimEvent::t).max().orElseThrow(), 0.0);
        assertEquals(List.of("Station 'st_1' defines mtbf without mttr; failures are disabled for this station."),
                result.kpi().warnings());
        assertTrue(events(result, SimEvent.MACHINE_STATE).stream().noneMatch(e -> "down".equals(e.state())));

        // mttr = 0 is present and valid: failures are instantaneous (zero down time, down + repaired events)
        SimulationResult instant = KERNEL.run(failureScenario(1.0, 0.0), 1, SimulationDetail.full);
        StationKpi instantSt = station(instant.kpi(), "st_1");
        assertEquals(0.0, instantSt.downSec(), 0.0);
        assertEquals(1.0, instantSt.availability(), 0.0);
        assertTrue(events(instant, SimEvent.MACHINE_STATE).stream().anyMatch(e -> "down".equals(e.state())));
        assertEquals(10, instant.kpi().throughputUnits());
        assertTrue(instant.kpi().warnings().isEmpty());
    }

    @Test
    void repairContinuesThroughBreakAndResumesWorkAfterwards() {
        // mtbf present, mttr longer than the remaining shift piece: the repair finishes off-shift
        // and the interrupted processing resumes at the next on-shift boundary.
        Scenario scenario = TestScenarios.line("scn_repair_break")
                .horizon(1000)
                .shift("shift_day", 0, 100, new ShiftBreak(40.0, 60.0))
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(50)).mtbf(15.0).mttr(30.0)
                        .in(2).out(2))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 1)
                .build();
        boolean checked = false;
        for (int seed = 1; seed <= 40 && !checked; seed++) {
            SimulationResult result = KERNEL.run(scenario, seed, SimulationDetail.full);
            StationKpi st = station(result.kpi(), "st_1");
            List<SimEvent> downs = events(result, SimEvent.MACHINE_STATE, "st_1").stream()
                    .filter(e -> "down".equals(e.state())).toList();
            if (downs.size() != 1) {
                continue;
            }
            SimEvent down = downs.get(0);
            // choose the branch where the 30 s repair spans into the break [40, 60)
            if (down.t() < 10.0 || down.t() + 30.0 >= 60.0) {
                continue;
            }
            // down time inside the shift calendar: from the failure until the break starts at 40 s
            assertEquals(40.0 - down.t(), st.downSec(), 1e-9);
            assertEquals(1.0 - (40.0 - down.t()) / 80.0, st.availability(), 1e-12);
            // repair completes at down.t + 30 inside the break: the machine pauses as idle and
            // resumes processing when the shift resumes at 60.
            SimEvent off = events(result, SimEvent.MACHINE_STATE, "st_1").stream()
                    .filter(e -> Math.abs(e.t() - (down.t() + 30.0)) < 1e-9).findFirst().orElseThrow();
            assertEquals("idle", off.state());
            assertEquals("repaired_off_shift", off.data().get("reason"));
            SimEvent resume = events(result, SimEvent.MACHINE_STATE, "st_1").stream()
                    .filter(e -> e.t() == 60.0).findFirst().orElseThrow();
            assertEquals("processing", resume.state());
            assertEquals("resume", resume.data().get("reason"));
            // 50 s of processing + 30 s repair + the remaining break time = 110 - down.t
            double finish = events(result, SimEvent.JOB_FINISH).get(0).t();
            assertEquals(110.0 - down.t(), finish, 1e-6);
            assertEquals(50.0, st.processingSec(), 1e-9);
            assertFractionsConsistent(result.kpi());
            checked = true;
        }
        assertTrue(checked, "no seed among 40 exercised the repair-through-break path");
    }

    // ------------------------------------------------------------------ scrap

    @Test
    void fullScrapStopsRoutingAndZeroesQuality() {
        Scenario scenario = TestScenarios.line("scn_scrap")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).scrap(1.0).in(10).out(10))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(5)).in(10).out(10))
                .product("p_A", "st_1", "st_2")
                .order("wo_1", "p_A", 4)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();

        assertEquals(0, kpi.throughputUnits());
        assertEquals(4, kpi.scrapUnits());
        assertEquals(1, kpi.ordersCompleted());
        assertEquals(1, kpi.ordersOnTime());
        StationKpi st1 = station(kpi, "st_1");
        StationKpi st2 = station(kpi, "st_2");
        assertEquals(0, st1.completedUnits());
        assertEquals(4, st1.scrapUnits());
        assertEquals(0.0, st1.quality(), 0.0);
        assertEquals(0.0, st1.oee(), 0.0);
        assertEquals(1.0, st1.availability(), 0.0);
        assertTrue(st1.performance() > 0.0);
        assertEquals(20.0, st1.processingSec(), 1e-9);
        assertEquals(0, st2.completedUnits());
        assertEquals(0, st2.scrapUnits());
        assertEquals(0.0, st2.utilization(), 0.0);
        assertEquals(0.0, st2.performance(), 0.0);
        assertEquals(0.0, st2.oee(), 0.0);
        // once every unit is scrapped the downstream station has no pending visit left -> idle
        assertTrue(stationEvents(result, SimEvent.JOB_START, "st_2").isEmpty());
        MachineStateAssert.lastState(events(result, SimEvent.MACHINE_STATE, "st_2"), "idle");
        assertTrue(st2.starvedSec() > 0.0);
        assertEquals(1.0, st2.idleFraction() + st2.starvedFraction(), 1e-9);
        assertTrue(st2.idleFraction() > 0.5, "expected the downstream station to fall idle: " + st2.idleFraction());

        List<SimEvent> finishes = events(result, SimEvent.JOB_FINISH);
        assertEquals(4, finishes.size());
        assertTrue(finishes.stream().allMatch(e -> Boolean.TRUE.equals(e.data().get("scrapped"))));
        assertEquals(Set.of("st_1"), finishes.stream().map(SimEvent::stationId).collect(java.util.stream.Collectors.toSet()));

        SimEvent done = events(result, SimEvent.ORDER_DONE).get(0);
        assertEquals("wo_1", done.orderId());
        assertEquals("wo_1", done.entityId());
        assertEquals("order", done.entityType());
        assertEquals(20.0, done.t(), 1e-9);
        assertEquals(0, done.data().get("produced"));
        assertEquals(4, done.data().get("scrap"));
    }

    @Test
    void partialScrapCountsInQualityKpi() {
        Scenario scenario = TestScenarios.line("scn_partial_scrap")
                .horizon(200)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).scrap(0.5).in(20).out(20))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 20)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();
        StationKpi st = station(kpi, "st_1");
        assertEquals(20, st.completedUnits() + st.scrapUnits());
        assertTrue(st.scrapUnits() > 0 && st.scrapUnits() < 20, "scrap " + st.scrapUnits());
        assertEquals(st.completedUnits(), kpi.throughputUnits());
        assertEquals(st.scrapUnits(), kpi.scrapUnits());
        assertEquals(st.completedUnits() / 20.0, st.quality(), 1e-12);
        assertEquals(1.0, st.availability(), 0.0);
        assertEquals(5.0 * 20 / 200.0, st.performance(), 1e-12);
        assertEquals(st.performance() * st.quality(), st.oee(), 1e-12);
        long scrappedFinishes = events(result, SimEvent.JOB_FINISH).stream()
                .filter(e -> Boolean.TRUE.equals(e.data().get("scrapped"))).count();
        assertEquals(st.scrapUnits(), (int) scrappedFinishes);
        SimEvent done = events(result, SimEvent.ORDER_DONE).get(0);
        assertEquals(st.completedUnits(), done.data().get("produced"));
        assertEquals(st.scrapUnits(), done.data().get("scrap"));
    }

    /** Small helper to express "the last machine.state event has this state". */
    private static final class MachineStateAssert {
        static void lastState(List<SimEvent> stateEvents, String expected) {
            assertFalse(stateEvents.isEmpty(), "expected machine.state events");
            assertEquals(expected, stateEvents.get(stateEvents.size() - 1).state());
        }
    }

    // ------------------------------------------------------------------ setup

    @Test
    void setupRunsOnlyOnProductChange() {
        Scenario scenario = TestScenarios.line("scn_setup")
                .horizon(300)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).setup(20.0).in(10).out(10))
                .product("p_A", "st_1")
                .product("p_B", "st_1")
                .order("wo_1", "p_A", 2, 0.0, null, 0)
                .order("wo_2", "p_B", 1, 100.0, null, 0)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        List<SimEvent> states = events(result, SimEvent.MACHINE_STATE, "st_1");

        // job 1 (p_A) starts at 0 without setup; job 3 (p_B) runs setup 100..120 then processing 120..125
        List<SimEvent> finishes = events(result, SimEvent.JOB_FINISH);
        assertEquals(List.of(5.0, 10.0, 125.0), finishes.stream().map(SimEvent::t).toList());
        List<SimEvent> setups = states.stream().filter(e -> "setup".equals(e.state())).toList();
        assertEquals(1, setups.size());
        assertEquals(100.0, setups.get(0).t(), 1e-9);
        assertEquals("p_B", setups.get(0).productId());
        assertEquals("product_change", setups.get(0).data().get("reason"));
        SimEvent processingAfterSetup = states.stream()
                .filter(e -> "processing".equals(e.state()) && e.t() >= 100.0).findFirst().orElseThrow();
        assertEquals(120.0, processingAfterSetup.t(), 1e-9);
        assertEquals("p_B", processingAfterSetup.productId());

        StationKpi st = station(result.kpi(), "st_1");
        assertEquals(20.0, st.setupSec(), 1e-9);
        assertEquals(15.0, st.processingSec(), 1e-9);
        assertEquals(20.0 / 300.0, st.setupFraction(), 1e-12);
        assertEquals(35.0 / 300.0, st.utilization(), 1e-12);
        assertEquals(3, result.kpi().throughputUnits());
        assertEquals(2, result.kpi().ordersCompleted());
        assertFractionsConsistent(result.kpi());
    }

    @Test
    void consecutiveJobsOfTheSameProductSkipSetup() {
        Scenario scenario = TestScenarios.line("scn_no_setup")
                .horizon(300)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).setup(20.0).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 2, 0.0, null, 0)
                .order("wo_2", "p_A", 1, 100.0, null, 0)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        assertTrue(events(result, SimEvent.MACHINE_STATE, "st_1").stream().noneMatch(e -> "setup".equals(e.state())));
        assertEquals(List.of(5.0, 10.0, 105.0),
                events(result, SimEvent.JOB_FINISH).stream().map(SimEvent::t).toList());
        assertEquals(0.0, station(result.kpi(), "st_1").setupSec(), 0.0);
    }

    @Test
    void setupAppliesBetweenDifferentProductsReleasedTogether() {
        Scenario scenario = TestScenarios.line("scn_setup_together")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).setup(20.0))
                .product("p_A", "st_1")
                .product("p_B", "st_1")
                .order("wo_1", "p_A", 1)
                .order("wo_2", "p_B", 1)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        assertEquals(List.of(5.0, 30.0), events(result, SimEvent.JOB_FINISH).stream().map(SimEvent::t).toList());
        assertEquals(20.0, station(result.kpi(), "st_1").setupSec(), 1e-9);
        assertEquals(1, events(result, SimEvent.MACHINE_STATE, "st_1").stream()
                .filter(e -> "setup".equals(e.state())).count());
    }

    // ------------------------------------------------------------------ buffers, blocking, starvation

    @Test
    void smallBuffersCauseBlockingAndStarvation() {
        Scenario small = TestScenarios.line("scn_small_buffers")
                .horizon(200)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(2)).out(1))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(10)).in(1).out(10))
                .product("p_A", "st_1", "st_2")
                .order("wo_1", "p_A", 5)
                .build();
        SimulationResult result = KERNEL.run(small, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();
        StationKpi st1 = station(kpi, "st_1");
        StationKpi st2 = station(kpi, "st_2");

        // st_1: processes 0-2, 2-4, 4-6, 6-8, is blocked 8-12 (out buffer full), processes 12-14,
        // is blocked 14-22, then idle. st_2: starved 0-2, processes 2-12, 12-22, 22-32, 32-42, 42-52.
        assertEquals(10.0, st1.processingSec(), 1e-9);
        assertEquals(12.0, st1.blockedSec(), 1e-9); // 4 s + 8 s
        assertEquals(0.0, st1.starvedSec(), 1e-9);
        assertEquals(178.0, st1.idleSec(), 1e-9);
        assertEquals(12.0 / 200.0, st1.blockedFraction(), 1e-12);
        assertEquals(10.0 / 200.0, st1.utilization(), 1e-12);
        assertEquals(50.0, st2.processingSec(), 1e-9);
        assertEquals(2.0, st2.starvedSec(), 1e-9);
        assertEquals(0.0, st2.blockedSec(), 1e-9);
        assertEquals(148.0, st2.idleSec(), 1e-9);
        assertEquals(5, kpi.throughputUnits());
        assertEquals(52.0, events(result, SimEvent.JOB_FINISH).stream().mapToDouble(SimEvent::t).max().orElseThrow(), 1e-9);
        assertFractionsConsistent(kpi);

        List<SimEvent> st1States = events(result, SimEvent.MACHINE_STATE, "st_1");
        List<Double> blockedAt = st1States.stream().filter(e -> "blocked".equals(e.state()))
                .map(SimEvent::t).toList();
        assertEquals(List.of(8.0, 14.0), blockedAt);
        assertEquals(6.0, stationEvents(result, SimEvent.BUFFER_PUSH, "st_1").stream()
                .filter(e -> e.entityId().equals("st_1.out")).map(SimEvent::t).toList().get(2), 1e-9);
        assertEquals(5, stationEvents(result, SimEvent.BUFFER_POP, "st_1").stream()
                .filter(e -> e.entityId().equals("st_1.out")).count());

        // Buffer occupancy never exceeds capacity, and buffers are only used with positive capacity.
        for (SimEvent event : result.events()) {
            if (event.type().equals(SimEvent.BUFFER_PUSH)) {
                int occupancy = ((Number) event.data().get("occupancy")).intValue();
                int capacity = ((Number) event.data().get("capacity")).intValue();
                assertTrue(capacity > 0, "push into zero-capacity buffer: " + event);
                assertTrue(occupancy >= 1 && occupancy <= capacity, "occupancy " + occupancy + " > " + capacity);
            }
            if (event.type().equals(SimEvent.BUFFER_POP)) {
                int occupancy = ((Number) event.data().get("occupancy")).intValue();
                assertTrue(occupancy >= 0);
            }
        }
        Set<String> buffers = new TreeSet<>();
        for (SimEvent event : result.events()) {
            if (event.type().equals(SimEvent.BUFFER_PUSH) || event.type().equals(SimEvent.BUFFER_POP)) {
                buffers.add(event.entityId());
            }
        }
        // the last station hands finished units straight to shipping, so its out buffer is unused
        assertEquals(Set.of("st_1.out", "st_2.in"), buffers);

        // With a large output buffer st_1 never blocks.
        Scenario large = TestScenarios.line("scn_large_buffers")
                .horizon(200)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(2)).out(10))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(10)).in(10).out(10))
                .product("p_A", "st_1", "st_2")
                .order("wo_1", "p_A", 5)
                .build();
        SimKpi largeKpi = KERNEL.run(large, 1, SimulationDetail.full).kpi();
        assertEquals(0.0, station(largeKpi, "st_1").blockedSec(), 1e-9);
        assertEquals(2.0, station(largeKpi, "st_2").starvedSec(), 1e-9);
        assertEquals(5, largeKpi.throughputUnits());
        assertFractionsConsistent(largeKpi);
    }

    @Test
    void zeroCapacityStationsHandOffDirectlyAndBlockUpstreamWhenDownOrBusy() {
        // st_1 has no buffers at all (default 0/0), st_2 is the last station and also unbuffered.
        // st_1 must stay blocked while st_2 works, yet the line must still complete all units.
        Scenario scenario = TestScenarios.line("scn_unbuffered")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(2)))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(10)))
                .product("p_A", "st_1", "st_2")
                .order("wo_1", "p_A", 3)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();
        StationKpi st1 = station(kpi, "st_1");
        StationKpi st2 = station(kpi, "st_2");
        // completes at 2 + 10 = 12; job 2 is held at st_1 (blocked 4..12) and starts at 12,
        // finishing at 22; job 3 is held 14..22 and finishes at 32.
        assertEquals(List.of(12.0, 22.0, 32.0),
                stationEvents(result, SimEvent.JOB_FINISH, "st_2").stream().map(SimEvent::t).toList());
        assertEquals(6.0, st1.processingSec(), 1e-9);
        assertEquals(16.0, st1.blockedSec(), 1e-9); // [4,12] + [14,22] held while st_2 is busy
        assertEquals(30.0, st2.processingSec(), 1e-9);
        assertEquals(2.0, st2.starvedSec(), 1e-9); // 0..2 waiting for the first unit
        assertEquals(3, kpi.throughputUnits());
        assertTrue(events(result, SimEvent.BUFFER_PUSH).isEmpty());
        assertTrue(events(result, SimEvent.BUFFER_POP).isEmpty());
        assertFractionsConsistent(kpi);
    }

    // ------------------------------------------------------------------ priorities

    @Test
    void higherPriorityOrderIsChosenNextWhenStationBecomesFree() {
        Scenario scenario = TestScenarios.line("scn_priority")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).out(10))
                .product("p_A", "st_1")
                .order("wo_low", "p_A", 2, 0.0, null, 1)
                .order("wo_high", "p_A", 2, 0.0, null, 9)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        List<SimEvent> starts = events(result, SimEvent.JOB_START);
        assertEquals(List.of("job_1", "job_3", "job_4", "job_2"), starts.stream().map(SimEvent::entityId).toList());
        assertEquals(List.of("wo_low", "wo_high", "wo_high", "wo_low"),
                starts.stream().map(SimEvent::orderId).toList());
        assertEquals(List.of(0.0, 5.0, 10.0, 15.0), starts.stream().map(SimEvent::t).toList());
        List<SimEvent> done = events(result, SimEvent.ORDER_DONE);
        assertEquals(2, done.size());
        assertEquals("wo_high", done.get(0).orderId());
        assertEquals(15.0, done.get(0).t(), 1e-9);
        assertEquals("wo_low", done.get(1).orderId());
        assertEquals(20.0, done.get(1).t(), 1e-9);
    }

    @Test
    void earlierReleaseStartsBeforeLaterHigherPriorityOrder() {
        Scenario scenario = TestScenarios.line("scn_release_priority")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(10)).out(10))
                .product("p_A", "st_1")
                .order("wo_early", "p_A", 1, 0.0, null, 1)
                .order("wo_late_high", "p_A", 1, 3.0, null, 100)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        List<SimEvent> starts = events(result, SimEvent.JOB_START);
        assertEquals(List.of("wo_early", "wo_late_high"), starts.stream().map(SimEvent::orderId).toList());
        assertEquals(List.of(0.0, 10.0), starts.stream().map(SimEvent::t).toList());
        assertEquals(3.0, events(result, SimEvent.JOB_ARRIVE).get(1).t(), 0.0);
    }

    // ------------------------------------------------------------------ transport

    private static Scenario transportScenario(boolean explicitConnections) {
        TestScenarios.ScenarioBuilder builder = TestScenarios.line(explicitConnections ? "scn_transport_explicit"
                        : "scn_transport_implicit")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).out(10))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(5)).in(10))
                .station(TestScenarios.station("st_3").cycle(TestScenarios.constant(5)).in(10))
                .station(TestScenarios.station("st_4").cycle(TestScenarios.constant(5)).in(10))
                // direct route st_1 -> st_3 (direct edge 10 s beats the 5 s path via st_2)
                .product("p_direct", "st_1", "st_3")
                // st_2 -> st_3 has no direct edge: shortest path st_2 -> st_4 -> st_3 = 1 + 4 = 5 s
                .product("p_via", "st_1", "st_2", "st_3")
                .order("wo_direct", "p_direct", 1, 0.0, null, 0)
                .order("wo_via", "p_via", 1, 20.0, null, 0);
        if (explicitConnections) {
            builder.connections(
                    new Connection("st_1", "st_2", ConnectionType.conveyor, 2.0),
                    new Connection("st_2", "st_4", ConnectionType.conveyor, 1.0),
                    new Connection("st_4", "st_3", ConnectionType.conveyor, 4.0),
                    new Connection("st_1", "st_3", ConnectionType.agv, 10.0));
        }
        return builder.build();
    }

    @Test
    void explicitConnectionsUseDirectEdgeThenShortestPath() {
        SimulationResult result = KERNEL.run(transportScenario(true), 1, SimulationDetail.full);
        assertEquals(List.of(
                        "job_1@st_1:0.0", "job_1@st_3:15.0",
                        "job_2@st_1:20.0", "job_2@st_2:27.0", "job_2@st_3:37.0"),
                events(result, SimEvent.JOB_START).stream()
                        .map(e -> e.entityId() + "@" + e.stationId() + ":" + e.t())
                        .toList());
        // final completions at st_3: job_1 at 15 + 5 = 20, job_2 at 37 + 5 = 42
        assertEquals(List.of(20.0, 42.0),
                stationEvents(result, SimEvent.JOB_FINISH, "st_3").stream().map(SimEvent::t).toList());
        assertTrue(result.kpi().warnings().isEmpty(), () -> "warnings: " + result.kpi().warnings());
        assertEquals(2, result.kpi().throughputUnits());
    }

    @Test
    void omittedConnectionsAreImplicitZeroTimeLinks() {
        SimulationResult result = KERNEL.run(transportScenario(false), 1, SimulationDetail.full);
        assertEquals(List.of(
                        "job_1@st_1:0.0", "job_1@st_3:5.0",
                        "job_2@st_1:20.0", "job_2@st_2:25.0", "job_2@st_3:30.0"),
                events(result, SimEvent.JOB_START).stream()
                        .map(e -> e.entityId() + "@" + e.stationId() + ":" + e.t())
                        .toList());
        assertEquals(List.of(10.0, 35.0),
                stationEvents(result, SimEvent.JOB_FINISH, "st_3").stream().map(SimEvent::t).toList());
        assertTrue(result.kpi().warnings().isEmpty());
    }

    @Test
    void unreachableExplicitConnectionWarnsAndUsesZeroTravelTime() {
        Scenario scenario = TestScenarios.line("scn_unreachable")
                .horizon(50)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).out(5))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(5)).in(5))
                .station(TestScenarios.station("st_3").cycle(TestScenarios.constant(5)).in(5))
                .product("p_A", "st_1", "st_2", "st_3")
                .connections(new Connection("st_1", "st_2", ConnectionType.conveyor, 1.0))
                .order("wo_1", "p_A", 1)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        assertEquals(List.of("job_1@st_1:0.0", "job_1@st_2:6.0", "job_1@st_3:11.0"),
                events(result, SimEvent.JOB_START).stream()
                        .map(e -> e.entityId() + "@" + e.stationId() + ":" + e.t())
                        .toList());
        assertEquals(List.of("No connection path from 'st_2' to 'st_3'; travel time was treated as 0."),
                result.kpi().warnings());
    }

    @Test
    void explicitConnectionsPreferTheFastestParallelEdge() {
        Scenario scenario = TestScenarios.line("scn_parallel_edges")
                .horizon(50)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).out(5))
                .station(TestScenarios.station("st_2").cycle(TestScenarios.constant(5)).in(5))
                .product("p_A", "st_1", "st_2")
                .connections(
                        new Connection("st_1", "st_2", ConnectionType.conveyor, 9.0),
                        new Connection("st_1", "st_2", ConnectionType.agv, 3.0))
                .order("wo_1", "p_A", 1)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        assertEquals(8.0, events(result, SimEvent.JOB_START, "job_1").stream()
                .filter(e -> e.stationId().equals("st_2")).findFirst().orElseThrow().t(), 1e-9);
    }

    // ------------------------------------------------------------------ KPI window, lead time, on-time

    @Test
    void kpiWindowExcludesWarmupWhileEventLogStartsAtZero() {
        Scenario scenario = TestScenarios.line("scn_window")
                .horizon(100)
                .warmup(25)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(10)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 10, 0.0, 45.0, 0)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        SimKpi kpi = result.kpi();

        // completions at 10, 20, ..., 100; only 30..100 fall inside (25, 100]
        assertEquals(8, kpi.throughputUnits());
        assertEquals(65.0, kpi.leadTimeAvgSec(), 1e-9); // (30+40+...+100)/8
        assertEquals(100.0, kpi.leadTimeP95Sec(), 1e-9); // nearest rank: ceil(0.95*8)-1 = 7
        assertEquals(1, kpi.ordersCompleted());
        assertEquals(0, kpi.ordersOnTime()); // completes at 100 > dueAt 45
        assertEquals(0.0, kpi.onTimeRate(), 0.0);
        StationKpi st = station(kpi, "st_1");
        assertEquals(75.0, st.availableSec(), 1e-9); // (25, 100]
        assertEquals(75.0, st.processingSec(), 1e-9); // 5 s of job 3 + 7 jobs * 10 s
        assertEquals(1.0, st.processingFraction(), 1e-9);
        assertEquals(1.0, st.utilization(), 1e-9);
        assertEquals(8, st.completedUnits());
        // events still start at t = 0 with job arrivals and the first completions before warm-up
        assertEquals(0.0, result.events().get(0).t(), 0.0);
        assertEquals(10, events(result, SimEvent.JOB_FINISH).size());
        assertEquals(10.0, events(result, SimEvent.JOB_FINISH).get(0).t(), 0.0);

        // without dueAt the order counts as on-time
        Scenario noDue = TestScenarios.line("scn_window_nodue")
                .horizon(100)
                .warmup(25)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(10)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 10, 0.0, null, 0)
                .build();
        SimKpi noDueKpi = KERNEL.run(noDue, 1, SimulationDetail.standard).kpi();
        assertEquals(1, noDueKpi.ordersCompleted());
        assertEquals(1, noDueKpi.ordersOnTime());
        assertEquals(1.0, noDueKpi.onTimeRate(), 0.0);
    }

    @Test
    void leadTimeP95UsesNearestRank() {
        Scenario scenario = TestScenarios.line("scn_p95")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(1)).in(20).out(20))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 20)
                .build();
        SimKpi kpi = KERNEL.run(scenario, 1, SimulationDetail.standard).kpi();
        assertEquals(20, kpi.throughputUnits());
        assertEquals(10.5, kpi.leadTimeAvgSec(), 1e-9); // 1..20
        assertEquals(19.0, kpi.leadTimeP95Sec(), 1e-9); // ceil(0.95 * 20) - 1 = 18 -> 19 s
    }

    @Test
    void onTimeRateCountsLateOrdersInTheKpiWindow() {
        Scenario scenario = TestScenarios.line("scn_ontime")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_ok", "p_A", 2, 0.0, 100.0, 0)
                .order("wo_late", "p_A", 2, 0.0, 15.0, 0)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimKpi kpi = result.kpi();
        // FIFO: wo_ok completes at 10 (<= 100), wo_late at 20 (> 15)
        assertEquals(2, kpi.ordersCompleted());
        assertEquals(1, kpi.ordersOnTime());
        assertEquals(0.5, kpi.onTimeRate(), 0.0);
        List<SimEvent> done = events(result, SimEvent.ORDER_DONE);
        assertEquals("wo_ok", done.get(0).orderId());
        assertEquals(Boolean.TRUE, done.get(0).data().get("onTime"));
        assertEquals(100.0, done.get(0).data().get("dueAt"));
        assertEquals("wo_late", done.get(1).orderId());
        assertEquals(Boolean.FALSE, done.get(1).data().get("onTime"));
        assertEquals(20.0, done.get(1).t(), 1e-9);
        // orders with dueAt carry produced, scrap, dueAt and onTime in the payload
        assertEquals(4, done.get(0).data().size());
        assertEquals(4, done.get(1).data().size());
    }

    @Test
    void orderThatCompletesBeforeWarmupIsExcludedFromOnTimeRate() {
        Scenario scenario = TestScenarios.line("scn_ontime_window")
                .horizon(100)
                .warmup(50)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_early", "p_A", 2, 0.0, 10.0, 0) // done at 10 (on time) but before warm-up
                .order("wo_late", "p_A", 2, 0.0, 15.0, 0) // done at 20 (late) before warm-up as well
                .order("wo_window", "p_A", 2, 60.0, 80.0, 0) // done at 70, inside the window
                .build();
        SimKpi kpi = KERNEL.run(scenario, 1, SimulationDetail.standard).kpi();
        assertEquals(3, eventsCountDone(scenario));
        assertEquals(1, kpi.ordersCompleted());
        assertEquals(1, kpi.ordersOnTime());
        assertEquals(1.0, kpi.onTimeRate(), 0.0);
    }

    private static int eventsCountDone(Scenario scenario) {
        return events(KERNEL.run(scenario, 1, SimulationDetail.standard), SimEvent.ORDER_DONE).size();
    }

    @Test
    void noOrdersMeansIdleStationsAndVacuousOnTimeRate() {
        Scenario scenario = TestScenarios.line("scn_idle")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(2).out(2))
                .product("p_A", "st_1")
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        SimKpi kpi = result.kpi();
        assertEquals(0, kpi.throughputUnits());
        assertEquals(0, kpi.ordersCompleted());
        assertEquals(1.0, kpi.onTimeRate(), 0.0);
        assertEquals(0.0, kpi.leadTimeAvgSec(), 0.0);
        assertEquals(0.0, kpi.leadTimeP95Sec(), 0.0);
        StationKpi st = station(kpi, "st_1");
        assertEquals(100.0, st.availableSec(), 1e-9);
        assertEquals(1.0, st.idleFraction(), 1e-9);
        assertEquals(0.0, st.utilization(), 0.0);
        assertEquals(0.0, st.performance(), 0.0);
        assertEquals(0.0, st.quality(), 0.0);
        assertEquals(0.0, st.oee(), 0.0);
        assertEquals(1, result.events().size()); // only shift.change on at t=0
        assertEquals(SimEvent.SHIFT_CHANGE, result.events().get(0).type());
        assertFractionsConsistent(kpi);
    }

    @Test
    void ordersReleasingAfterHorizonAndUnroutableInputsAreWarnedAndIgnored() {
        Scenario scenario = TestScenarios.line("scn_warnings")
                .horizon(100)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(5))
                .product("p_A", "st_1")
                .product("p_B", "st_1", "st_missing")
                .order("wo_late", "p_A", 2, 500.0, null, null)
                .order("wo_unknown", "p_missing", 2)
                .order("wo_ok", "p_A", 1)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        List<String> warnings = result.kpi().warnings();
        assertEquals(3, warnings.size(), () -> "warnings: " + warnings);
        assertTrue(warnings.get(0).contains("references unknown station 'st_missing'"), warnings.get(0));
        assertTrue(warnings.get(1).contains("Order 'wo_late' releases at 500 s after the horizon"), warnings.get(1));
        assertTrue(warnings.get(2).contains("Order 'wo_unknown' references unknown product 'p_missing'"),
                warnings.get(2));
        assertEquals(1, events(result, SimEvent.JOB_ARRIVE).size());
        assertEquals(1, result.kpi().throughputUnits());
        assertTrue(events(result, SimEvent.JOB_FINISH).get(0).t() <= 100.0);
    }

    @Test
    void duplicateStationsAndProductsAreIgnoredWithWarnings() {
        Scenario base = TestScenarios.line("scn_duplicates")
                .horizon(50)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(5)).in(5).out(5))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 1)
                .build();
        List<com.virtualpath.sim.scenario.Station> duplicatedStations = new ArrayList<>(
                base.zones().get(0).lines().get(0).stations());
        duplicatedStations.add(TestScenarios.station("st_1").cycle(TestScenarios.constant(1)).build(5));
        com.virtualpath.sim.scenario.Zone zone = new com.virtualpath.sim.scenario.Zone("zone_1", "Zone 1",
                List.of(new com.virtualpath.sim.scenario.Line("line_1", "Line 1", duplicatedStations)));
        List<com.virtualpath.sim.scenario.Product> products = new ArrayList<>(base.products());
        products.add(new com.virtualpath.sim.scenario.Product("p_A", "dup", List.of("st_1"), List.of("mat_1")));
        Scenario scenario = new Scenario("1.0", "scn_duplicates", "dups", null, base.units(), List.of(zone),
                products, base.orders(), base.shifts(), null, null, base.simulation(), null);

        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.standard);
        assertEquals(List.of(
                "Duplicate station id 'st_1' was ignored.",
                "Duplicate product id 'p_A' was ignored."), result.kpi().warnings());
        // the first station definition (5 s cycle) is used, not the duplicate (1 s)
        assertEquals(5.0, events(result, SimEvent.JOB_FINISH).get(0).t(), 0.0);
    }

    @Test
    void zeroCycleTimeCompletesAtReleaseWithoutHanging() {
        Scenario scenario = TestScenarios.line("scn_zero_cycle")
                .horizon(10)
                .station(TestScenarios.station("st_1").cycle(TestScenarios.constant(0)).in(10).out(10))
                .product("p_A", "st_1")
                .order("wo_1", "p_A", 3)
                .build();
        SimulationResult result = KERNEL.run(scenario, 1, SimulationDetail.full);
        assertEquals(3, events(result, SimEvent.JOB_START).size());
        assertEquals(3, events(result, SimEvent.JOB_FINISH).size());
        assertTrue(result.events().stream().allMatch(e -> e.t() == 0.0));
        SimEvent done = events(result, SimEvent.ORDER_DONE).get(0);
        assertEquals(0.0, done.t(), 0.0);
        assertEquals(3, done.data().get("produced"));
        // t = 0 is excluded from the KPI window (warmup, horizon]
        assertEquals(0, result.kpi().throughputUnits());
    }

    // ------------------------------------------------------------------ detail levels

    @Test
    void detailLevelsFilterTheEventLog() {
        Scenario scenario = example("scenario-inspection-line.json");
        SimulationResult full = KERNEL.run(scenario, 1, SimulationDetail.full);
        SimulationResult standard = KERNEL.run(scenario, 1, SimulationDetail.standard);
        SimulationResult minimal = KERNEL.run(scenario, 1, SimulationDetail.minimal);

        Set<String> fullTypes = new TreeSet<>();
        full.events().forEach(e -> fullTypes.add(e.type()));
        assertEquals(new TreeSet<>(Set.of("job.arrive", "job.start", "job.finish", "machine.state",
                "buffer.push", "buffer.pop", "order.done", "shift.change")), fullTypes);
        assertTrue(full.events().stream().anyMatch(e -> e.type().equals("machine.state") && e.state() != null));

        Set<String> standardTypes = new TreeSet<>();
        standard.events().forEach(e -> standardTypes.add(e.type()));
        assertFalse(standardTypes.contains("buffer.push"));
        assertFalse(standardTypes.contains("buffer.pop"));
        assertTrue(standardTypes.containsAll(Set.of("job.arrive", "job.start", "job.finish", "machine.state",
                "order.done", "shift.change")));

        for (SimEvent event : minimal.events()) {
            if (event.type().equals("machine.state")) {
                assertEquals("down", event.state(), "minimal keeps only down transitions");
            } else {
                assertTrue(event.type().equals("order.done") || event.type().equals("shift.change"),
                        "unexpected minimal event " + event);
            }
        }
        assertEquals(2, events(minimal, SimEvent.ORDER_DONE).size());
        assertEquals(3, events(minimal, SimEvent.SHIFT_CHANGE).size());

        assertEquals(0, minimal.kpi().eventCount() - minimal.events().size());
        assertEquals(full.events().size(), full.kpi().eventCount());
        assertEquals(standard.events().size(), standard.kpi().eventCount());
        assertEquals(SimulationDetail.minimal, minimal.kpi().detail());
        assertEquals(SimulationDetail.standard, standard.kpi().detail());
        assertEquals(SimulationDetail.full, full.kpi().detail());

        // less detailed logs are ordered subsequences of more detailed ones
        assertSubsequence(lines(minimal), lines(standard));
        assertSubsequence(lines(standard), lines(full));
        // KPIs other than detail and eventCount are identical across detail levels
        SimKpi f = full.kpi();
        SimKpi s = standard.kpi();
        SimKpi m = minimal.kpi();
        assertEquals(f.throughputUnits(), m.throughputUnits());
        assertEquals(f.leadTimeAvgSec(), m.leadTimeAvgSec(), 0.0);
        assertEquals(f.stations(), m.stations());
        assertEquals(s.bottlenecks(), f.bottlenecks());
        assertTrue(f.eventCount() > s.eventCount() && s.eventCount() > m.eventCount());
    }

    private static void assertSubsequence(List<String> sub, List<String> sup) {
        int i = 0;
        for (String line : sup) {
            if (i < sub.size() && sub.get(i).equals(line)) {
                i++;
            }
        }
        assertEquals(sub.size(), i, "expected filtered log to be an ordered subsequence of the full log");
    }

    @Test
    void customDetailAndEventPayloadsAreConsistent() {
        Scenario scenario = example("scenario-machining.json");
        SimulationResult full = KERNEL.run(scenario, 101, SimulationDetail.full);
        Map<String, Long> counts = new LinkedHashMapCount();
        for (SimEvent event : full.events()) {
            counts.merge(event.type(), 1L, Long::sum);
            switch (event.type()) {
                case SimEvent.JOB_ARRIVE, SimEvent.JOB_START -> {
                    assertEquals("job", event.entityType());
                    assertNotNull(event.orderId());
                    assertNotNull(event.productId());
                    assertNotNull(event.stationId());
                    assertTrue(event.entityId().startsWith("job_"), event.entityId());
                }
                case SimEvent.JOB_FINISH -> {
                    assertEquals("job", event.entityType());
                    assertNotNull(event.orderId());
                    assertNotNull(event.productId());
                    assertNotNull(event.stationId());
                    assertNotNull(event.data().get("scrapped"));
                    assertTrue(((Number) event.data().get("cycleTime")).doubleValue() >= 0.0);
                }
                case SimEvent.MACHINE_STATE -> {
                    assertEquals("machine", event.entityType());
                    assertNotNull(event.state());
                    assertTrue(event.stationId() == null, "machine.state does not carry stationId in v1 logs");
                }
                case SimEvent.BUFFER_PUSH, SimEvent.BUFFER_POP -> {
                    assertEquals("buffer", event.entityType());
                    assertNotNull(event.orderId());
                    assertNotNull(event.stationId());
                    assertNotNull(event.data().get("jobId"));
                    assertNotNull(event.data().get("occupancy"));
                    assertNotNull(event.data().get("capacity"));
                }
                case SimEvent.ORDER_DONE -> {
                    assertEquals("order", event.entityType());
                    assertEquals(event.entityId(), event.orderId());
                    assertNotNull(event.data().get("produced"));
                    assertNotNull(event.data().get("scrap"));
                }
                case SimEvent.SHIFT_CHANGE -> {
                    assertEquals("shift", event.entityType());
                    assertNotNull(event.data().get("state"));
                }
                default -> throw new AssertionError("unexpected event type " + event.type());
            }
        }
        Function<String, Long> count = counts::get;
        assertTrue(count.apply("order.done") == 3L, "3 orders done: " + counts);
        assertEquals(300L, (long) count.apply("job.arrive"));
        assertTrue(count.apply("machine.state") > 0);
        assertTrue(count.apply("buffer.push") > 0);
        assertTrue(count.apply("buffer.pop") > 0);
        // every machine.state transitions between valid state names; processing -> down -> processing resumes
        Set<String> states = Set.of("idle", "setup", "processing", "blocked", "starved", "down");
        for (SimEvent event : full.events()) {
            if (event.type().equals(SimEvent.MACHINE_STATE)) {
                assertTrue(states.contains(event.state()), "bad state " + event.state());
            }
        }
    }

    private static final class LinkedHashMapCount extends java.util.LinkedHashMap<String, Long> {
    }
}
