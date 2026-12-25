package com.virtualpath.sim.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.virtualpath.sim.des.DesKernel;
import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.des.StationKpi;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;

class KpiAggregatorTest {

    private static final double EPS = 1e-9;

    private static SimKpi simpleKpi(int seed, int throughput, double leadAvg, double onTime, int scrap,
            List<StationKpi> stations, List<String> warnings) {
        return new SimKpi("scn_x", seed, SimulationDetail.standard, 100.0, 0.0, throughput, leadAvg, leadAvg + 1.0,
                onTime, 2, 1, scrap, 0.25, 0.5, stations, List.of(), warnings, 10);
    }

    private static StationKpi station(String id, double utilization, int completed, int scrap) {
        return new StationKpi(id, 100.0, 40.0, 10.0, 5.0, 5.0, 0.0, 40.0, utilization, 0.4, 0.1, 0.05, 0.05, 0.0,
                0.4, completed, scrap, 1.0, 0.5, 0.9, 0.45);
    }

    @Test
    void aggregatesAreArithmeticMeansOfPerSeedKpis() {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-inspection-line.json"));
        DesKernel kernel = new DesKernel();
        List<SimKpi> kpis = new ArrayList<>();
        for (int seed : List.of(1, 2, 3)) {
            kpis.add(kernel.run(scenario, seed, SimulationDetail.standard).kpi());
        }

        KpiAggregate aggregate = KpiAggregator.aggregate(kpis);

        assertEquals(3, aggregate.seedCount());
        assertEquals(80.0, aggregate.throughputUnits(), EPS);
        assertEquals(mean(kpis, k -> k.throughputUnits()), aggregate.throughputUnits(), EPS);
        assertEquals(mean(kpis, k -> k.leadTimeAvgSec()), aggregate.leadTimeAvgSec(), EPS);
        assertEquals(mean(kpis, k -> k.leadTimeP95Sec()), aggregate.leadTimeP95Sec(), EPS);
        assertEquals(1.0, aggregate.onTimeRate(), EPS);
        assertEquals(1.0, aggregate.ordersCompleted(), EPS);
        assertEquals(1.0, aggregate.ordersOnTime(), EPS);
        assertEquals(0.0, aggregate.scrapUnits(), EPS);
        assertEquals(mean(kpis, k -> k.averageUtilization()), aggregate.averageUtilization(), EPS);
        assertEquals(mean(kpis, k -> k.maximumUtilization()), aggregate.maximumUtilization(), EPS);
        assertTrue(aggregate.warnings().isEmpty());

        assertEquals(List.of("st_10", "st_20", "st_30", "st_40"),
                aggregate.stations().stream().map(StationAggregate::stationId).toList());
        for (StationAggregate station : aggregate.stations()) {
            StationKpi seed1 = kpis.get(0).stations().stream()
                    .filter(s -> s.stationId().equals(station.stationId())).findFirst().orElseThrow();
            assertEquals(seed1.availableSec(), station.availableSec(), EPS);
            assertEquals(seed1.completedUnits(), station.completedUnits(), EPS);
            assertEquals(mean(kpis, k -> k.stations().stream()
                    .filter(s -> s.stationId().equals(station.stationId())).findFirst().orElseThrow().utilization()),
                    station.utilization(), EPS);
            assertEquals(mean(kpis, k -> k.stations().stream()
                    .filter(s -> s.stationId().equals(station.stationId())).findFirst().orElseThrow().oee()),
                    station.oee(), 1e-9);
            // oee stays consistent with the mean components
            assertEquals(station.availability() * station.performance() * station.quality(), station.oee(), EPS);
            double fractionSum = station.processingFraction() + station.setupFraction() + station.blockedFraction()
                    + station.starvedFraction() + station.downFraction() + station.idleFraction();
            assertEquals(1.0, fractionSum, EPS);
        }
    }

    @Test
    void warningsAreMergedInFirstSeenOrderWithoutDuplicates() {
        List<StationKpi> stations = List.of(station("st_1", 0.5, 4, 0));
        SimKpi a = simpleKpi(1, 10, 5.0, 1.0, 0, stations, List.of("w1", "w2"));
        SimKpi b = simpleKpi(2, 20, 7.0, 0.5, 2, stations, List.of("w2", "w3"));
        SimKpi c = simpleKpi(3, 30, 9.0, 0.0, 4, List.of(station("st_1", 0.7, 6, 1), station("st_2", 0.2, 1, 0)),
                List.of());

        KpiAggregate aggregate = KpiAggregator.aggregate(List.of(a, b, c));

        assertEquals(3, aggregate.seedCount());
        assertEquals(20.0, aggregate.throughputUnits(), EPS);
        assertEquals(7.0, aggregate.leadTimeAvgSec(), EPS);
        assertEquals(8.0, aggregate.leadTimeP95Sec(), EPS);
        assertEquals(0.5, aggregate.onTimeRate(), EPS);
        assertEquals(2.0, aggregate.ordersCompleted(), EPS);
        assertEquals(1.0, aggregate.ordersOnTime(), EPS);
        assertEquals(2.0, aggregate.scrapUnits(), EPS);
        assertEquals(List.of("w1", "w2", "w3"), aggregate.warnings());
        assertEquals(List.of("st_1", "st_2"),
                aggregate.stations().stream().map(StationAggregate::stationId).toList());
        // st_2 only exists in seed 3 -> its mean equals seed 3's values
        StationAggregate st2 = aggregate.stations().get(1);
        assertEquals(0.2, st2.utilization(), EPS);
        assertEquals(1.0, st2.completedUnits(), EPS);
        // st_1 is averaged over all three seeds
        StationAggregate st1 = aggregate.stations().get(0);
        assertEquals((0.5 + 0.5 + 0.7) / 3.0, st1.utilization(), EPS);
        assertEquals((4.0 + 4.0 + 6.0) / 3.0, st1.completedUnits(), EPS);
    }

    @Test
    void singleKpiAggregateEqualsItsValues() {
        List<StationKpi> stations = List.of(station("st_1", 0.5, 4, 1));
        SimKpi only = simpleKpi(1, 10, 5.0, 0.5, 3, stations, List.of("w"));
        KpiAggregate aggregate = KpiAggregator.aggregate(List.of(only));
        assertEquals(1, aggregate.seedCount());
        assertEquals(10.0, aggregate.throughputUnits(), EPS);
        assertEquals(5.0, aggregate.leadTimeAvgSec(), EPS);
        assertEquals(0.5, aggregate.onTimeRate(), EPS);
        assertEquals(3.0, aggregate.scrapUnits(), EPS);
        assertEquals(List.of("w"), aggregate.warnings());
        assertEquals(0.5, aggregate.stations().get(0).utilization(), EPS);
    }

    @Test
    void emptyInputIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> KpiAggregator.aggregate(List.of()));
        assertThrows(IllegalArgumentException.class, () -> KpiAggregator.aggregate(null));
    }

    private static double mean(List<SimKpi> kpis, java.util.function.ToDoubleFunction<SimKpi> extractor) {
        return kpis.stream().mapToDouble(extractor).average().orElseThrow();
    }
}
