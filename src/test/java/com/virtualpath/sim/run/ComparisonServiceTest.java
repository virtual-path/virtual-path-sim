package com.virtualpath.sim.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.virtualpath.sim.scenario.SimulationDetail;

class ComparisonServiceTest {

    private static final double EPS = 1e-9;

    // ------------------------------------------------------------------ in-memory run store

    private static final class MemoryRunStore implements RunStore {
        private final Map<String, SimRunRecord> runs = new LinkedHashMap<>();

        void add(SimRunRecord record) {
            runs.put(record.runId(), record);
        }

        @Override
        public String newRunId() {
            return "run_" + runs.size();
        }

        @Override
        public SimRunRecord create(SimRunRecord record, Map<Integer, List<com.virtualpath.sim.des.SimEvent>> eventsBySeed) {
            runs.put(record.runId(), record);
            return record;
        }

        @Override
        public Optional<SimRunRecord> findById(String runId) {
            return Optional.ofNullable(runs.get(runId));
        }

        @Override
        public List<SimRunRecord> findAll() {
            return List.copyOf(runs.values());
        }

        @Override
        public List<SimRunRecord> findByScenarioId(String scenarioId) {
            return runs.values().stream().filter(r -> scenarioId.equals(r.scenarioId())).toList();
        }

        @Override
        public Optional<Path> eventLogFile(String runId, int seed) {
            return Optional.empty();
        }

        @Override
        public Path getDirectory() {
            return Path.of(".");
        }
    }

    private static StationAggregate station(String id, double utilization, double oee) {
        return new StationAggregate(id, 100.0, 40.0, 10.0, 5.0, 5.0, 0.0, 40.0, utilization, 0.4, 0.1, 0.05, 0.05,
                0.0, 0.4, 50.0, 1.0, 1.0, 0.5, 0.9, oee);
    }

    private static SimRunRecord run(String runId, String scenarioId, double throughput, double leadAvg,
            double onTimeRate, double scrapUnits, List<StationAggregate> stations) {
        KpiAggregate aggregate = new KpiAggregate(3, throughput, leadAvg, leadAvg + 2.0, onTimeRate, 2.0, onTimeRate * 2.0,
                scrapUnits, 0.375, 0.5, stations, List.of());
        return new SimRunRecord(runId, scenarioId, SimRunRecord.STATUS_COMPLETED, "2026-12-25T10:00:00.000Z",
                SimulationDetail.standard, List.of(1, 2, 3), List.of(), aggregate, List.of());
    }

    private static KpiDeltaRow row(ComparisonResult result, String kpi) {
        return result.kpis().stream().filter(r -> r.kpi().equals(kpi)).findFirst().orElseThrow();
    }

    private static StationUtilizationRow stationRow(ComparisonResult result, String stationId) {
        return result.stations().stream().filter(r -> r.stationId().equals(stationId)).findFirst().orElseThrow();
    }

    @Test
    void deltasAreComputedAgainstTheFirstRun() {
        MemoryRunStore store = new MemoryRunStore();
        store.add(run("run_a", "scn_a", 100.0, 20.0, 0.8, 0.0,
                List.of(station("st_1", 0.5, 0.4), station("st_2", 0.25, 0.2))));
        store.add(run("run_b", "scn_a", 80.0, 25.0, 0.9, 4.0,
                List.of(station("st_1", 0.4, 0.3), station("st_2", 0.30, 0.25))));
        store.add(run("run_c", "scn_b", 120.0, 15.0, 1.0, 2.0,
                List.of(station("st_1", 0.6, 0.5), station("st_3", 0.1, 0.1))));
        ComparisonService service = new ComparisonService(store);

        ComparisonResult result = service.compare(new ComparisonRequest(List.of("run_a", "run_b", "run_c")));

        assertEquals("run_a", result.baselineRunId());
        assertEquals(List.of("run_a", "run_b", "run_c"), result.runIds());
        assertEquals(3, result.runs().size());
        assertEquals(List.of("run_a", "run_b", "run_c"),
                result.runs().stream().map(RunAggregateView::runId).toList());
        assertEquals("scn_b", result.runs().get(2).scenarioId());
        assertEquals(store.findById("run_b").orElseThrow().aggregate(), result.runs().get(1).aggregate());

        // fixed KPI row order
        assertEquals(List.of("throughputUnits", "leadTimeAvgSec", "leadTimeP95Sec", "onTimeRate", "ordersCompleted",
                "ordersOnTime", "scrapUnits", "averageUtilization", "maximumUtilization"),
                result.kpis().stream().map(KpiDeltaRow::kpi).toList());

        // throughputUnits: 100 -> 80 -> 120
        KpiDeltaRow throughput = row(result, "throughputUnits");
        assertEquals(100.0, throughput.baseline(), EPS);
        KpiValue a = throughput.values().get(0);
        assertEquals("run_a", a.runId());
        assertEquals(100.0, a.value(), EPS);
        assertEquals(0.0, a.absoluteDelta(), EPS);
        assertEquals(0.0, a.percentageDelta(), EPS);
        KpiValue b = throughput.values().get(1);
        assertEquals("run_b", b.runId());
        assertEquals(80.0, b.value(), EPS);
        assertEquals(-20.0, b.absoluteDelta(), EPS);
        assertEquals(-20.0, b.percentageDelta(), EPS);
        KpiValue c = throughput.values().get(2);
        assertEquals(120.0, c.value(), EPS);
        assertEquals(20.0, c.absoluteDelta(), EPS);
        assertEquals(20.0, c.percentageDelta(), EPS);

        // leadTimeAvgSec: 20 -> 25 (+5, +25%) -> 15 (-5, -25%)
        KpiDeltaRow lead = row(result, "leadTimeAvgSec");
        assertEquals(20.0, lead.baseline(), EPS);
        assertEquals(5.0, lead.values().get(1).absoluteDelta(), EPS);
        assertEquals(25.0, lead.values().get(1).percentageDelta(), EPS);
        assertEquals(-5.0, lead.values().get(2).absoluteDelta(), EPS);
        assertEquals(-25.0, lead.values().get(2).percentageDelta(), EPS);

        // percentage is undefined (null) when the baseline value is 0
        KpiDeltaRow scrap = row(result, "scrapUnits");
        assertEquals(0.0, scrap.baseline(), EPS);
        assertEquals(0.0, scrap.values().get(0).absoluteDelta(), EPS);
        assertEquals(0.0, scrap.values().get(0).percentageDelta(), EPS);
        assertEquals(4.0, scrap.values().get(1).absoluteDelta(), EPS);
        assertNull(scrap.values().get(1).percentageDelta());
        assertEquals(2.0, scrap.values().get(2).absoluteDelta(), EPS);
        assertNull(scrap.values().get(2).percentageDelta());

        // onTimeRate: 0.8 -> 0.9 (+0.1, +12.5%) -> 1.0 (+0.2, +25%)
        KpiDeltaRow onTime = row(result, "onTimeRate");
        assertEquals(0.1, onTime.values().get(1).absoluteDelta(), 1e-12);
        assertEquals(12.5, onTime.values().get(1).percentageDelta(), 1e-9);
        assertEquals(0.2, onTime.values().get(2).absoluteDelta(), 1e-12);
        assertEquals(25.0, onTime.values().get(2).percentageDelta(), 1e-9);

        // per-station utilization table: rows sorted by stationId, missing stations yield null cells
        assertEquals(List.of("st_1", "st_2", "st_3"),
                result.stations().stream().map(StationUtilizationRow::stationId).toList());
        StationUtilizationRow st1 = stationRow(result, "st_1");
        assertEquals(0.5, st1.baseline(), EPS);
        assertEquals(0.5, st1.values().get(0).utilization(), EPS);
        assertEquals(0.0, st1.values().get(0).absoluteDelta(), EPS);
        assertEquals(0.0, st1.values().get(0).percentageDelta(), EPS);
        assertEquals(0.4, st1.values().get(1).utilization(), EPS);
        assertEquals(-0.1, st1.values().get(1).absoluteDelta(), 1e-12);
        assertEquals(-20.0, st1.values().get(1).percentageDelta(), 1e-9);
        assertEquals(0.6, st1.values().get(2).utilization(), EPS);
        assertEquals(0.1, st1.values().get(2).absoluteDelta(), 1e-12);
        assertEquals(20.0, st1.values().get(2).percentageDelta(), 1e-9);

        StationUtilizationRow st2 = stationRow(result, "st_2");
        assertEquals(0.25, st2.baseline(), EPS);
        assertEquals(0.30, st2.values().get(1).utilization(), EPS);
        assertEquals(0.05, st2.values().get(1).absoluteDelta(), 1e-12);
        assertEquals(20.0, st2.values().get(1).percentageDelta(), 1e-9);
        // run_c has no st_2
        assertNull(st2.values().get(2).utilization());
        assertNull(st2.values().get(2).absoluteDelta());
        assertNull(st2.values().get(2).percentageDelta());

        StationUtilizationRow st3 = stationRow(result, "st_3");
        // baseline run has no st_3 -> no baseline and no deltas, only run_c has a utilization value
        assertNull(st3.baseline());
        assertNull(st3.values().get(0).utilization());
        assertNull(st3.values().get(1).utilization());
        assertEquals(0.1, st3.values().get(2).utilization(), EPS);
        assertNull(st3.values().get(2).absoluteDelta());
        assertNull(st3.values().get(2).percentageDelta());
    }

    @Test
    void identicalRunsProduceZeroDeltas() {
        MemoryRunStore store = new MemoryRunStore();
        SimRunRecord base = run("run_a", "scn_a", 100.0, 20.0, 0.8, 2.0, List.of(station("st_1", 0.5, 0.4)));
        store.add(base);
        store.add(run("run_b", "scn_a", 100.0, 20.0, 0.8, 2.0, List.of(station("st_1", 0.5, 0.4))));
        ComparisonResult result = new ComparisonService(store).compare(new ComparisonRequest(List.of("run_a", "run_b")));

        for (KpiDeltaRow row : result.kpis()) {
            assertEquals(0.0, row.values().get(1).absoluteDelta(), EPS, row.kpi());
            assertEquals(0.0, row.values().get(1).percentageDelta(), EPS, row.kpi());
        }
        StationUtilizationRow row = result.stations().get(0);
        assertEquals(0.0, row.values().get(1).absoluteDelta(), EPS);
        assertEquals(0.0, row.values().get(1).percentageDelta(), EPS);
    }

    @Test
    void unknownRunIdsAndInvalidRequestsAreRejected() {
        MemoryRunStore store = new MemoryRunStore();
        store.add(run("run_a", "scn_a", 100.0, 20.0, 0.8, 0.0, List.of(station("st_1", 0.5, 0.4))));
        store.add(run("run_b", "scn_a", 90.0, 21.0, 0.7, 1.0, List.of(station("st_1", 0.45, 0.35))));
        ComparisonService service = new ComparisonService(store);

        assertThrows(ComparisonRequestException.class,
                () -> service.compare(new ComparisonRequest(List.of("run_a", "run_a"))));
        assertThrows(ComparisonRequestException.class,
                () -> service.compare(new ComparisonRequest(List.of("run_a"))));
        assertThrows(ComparisonRequestException.class, () -> service.compare(null));

        RunNotFoundException notFound = assertThrows(RunNotFoundException.class,
                () -> service.compare(new ComparisonRequest(List.of("run_a", "run_missing"))));
        assertEquals("run_missing", notFound.getRunId());
        assertEquals("Simulation run 'run_missing' was not found.", notFound.getMessage());

        // the baseline itself missing is reported as 404 as well
        assertThrows(RunNotFoundException.class,
                () -> service.compare(new ComparisonRequest(List.of("run_missing", "run_a"))));

        ComparisonResult result = service.compare(new ComparisonRequest(List.of("run_b", "run_a")));
        // baseline is the first run of the request, not the oldest
        assertEquals("run_b", result.baselineRunId());
        KpiDeltaRow throughput = row(result, "throughputUnits");
        assertEquals(90.0, throughput.baseline(), EPS);
        assertEquals(10.0, throughput.values().get(1).absoluteDelta(), EPS);
        assertNotNull(throughput.values().get(1).percentageDelta());
        assertTrue(throughput.values().get(1).percentageDelta() > 11.11 && throughput.values().get(1).percentageDelta() < 11.12);
    }
}
