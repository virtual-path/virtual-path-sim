package com.virtualpath.sim.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.des.StationKpi;

/**
 * Folds the per-seed KPIs of a run into one {@link KpiAggregate} by arithmetic mean.
 * Deterministic: stations keep the order of the first seed's KPI list, warnings keep first-seen
 * order and duplicates are removed.
 */
public final class KpiAggregator {

    private KpiAggregator() {
    }

    public static KpiAggregate aggregate(List<SimKpi> kpis) {
        if (kpis == null || kpis.isEmpty()) {
            throw new IllegalArgumentException("At least one SimKpi is required to aggregate.");
        }
        int n = kpis.size();
        double throughput = 0.0;
        double leadAvg = 0.0;
        double leadP95 = 0.0;
        double onTime = 0.0;
        double ordersCompleted = 0.0;
        double ordersOnTime = 0.0;
        double scrap = 0.0;
        double avgUtil = 0.0;
        double maxUtil = 0.0;
        LinkedHashSet<String> warnings = new LinkedHashSet<>();

        Map<String, double[]> sums = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SimKpi kpi : kpis) {
            throughput += kpi.throughputUnits();
            leadAvg += kpi.leadTimeAvgSec();
            leadP95 += kpi.leadTimeP95Sec();
            onTime += kpi.onTimeRate();
            ordersCompleted += kpi.ordersCompleted();
            ordersOnTime += kpi.ordersOnTime();
            scrap += kpi.scrapUnits();
            avgUtil += kpi.averageUtilization();
            maxUtil += kpi.maximumUtilization();
            warnings.addAll(kpi.warnings());
            for (StationKpi station : kpi.stations()) {
                double[] accumulator = sums.computeIfAbsent(station.stationId(), id -> new double[19]);
                counts.merge(station.stationId(), 1, Integer::sum);
                accumulator[0] += station.availableSec();
                accumulator[1] += station.processingSec();
                accumulator[2] += station.setupSec();
                accumulator[3] += station.blockedSec();
                accumulator[4] += station.starvedSec();
                accumulator[5] += station.downSec();
                accumulator[6] += station.idleSec();
                accumulator[7] += station.utilization();
                accumulator[8] += station.processingFraction();
                accumulator[9] += station.setupFraction();
                accumulator[10] += station.blockedFraction();
                accumulator[11] += station.starvedFraction();
                accumulator[12] += station.downFraction();
                accumulator[13] += station.idleFraction();
                accumulator[14] += station.completedUnits();
                accumulator[15] += station.scrapUnits();
                accumulator[16] += station.availability();
                accumulator[17] += station.performance();
                accumulator[18] += station.quality();
                // oee is derived from the mean components to keep oee == availability*performance*quality
            }
        }
        List<StationAggregate> stations = new ArrayList<>(sums.size());
        for (Map.Entry<String, double[]> entry : sums.entrySet()) {
            double[] a = entry.getValue();
            double count = counts.get(entry.getKey());
            double availability = a[16] / count;
            double performance = a[17] / count;
            double quality = a[18] / count;
            stations.add(new StationAggregate(
                    entry.getKey(),
                    a[0] / count, a[1] / count, a[2] / count, a[3] / count, a[4] / count, a[5] / count, a[6] / count,
                    a[7] / count, a[8] / count, a[9] / count, a[10] / count, a[11] / count, a[12] / count, a[13] / count,
                    a[14] / count, a[15] / count,
                    availability, performance, quality, availability * performance * quality));
        }
        return new KpiAggregate(
                n,
                throughput / n,
                leadAvg / n,
                leadP95 / n,
                onTime / n,
                ordersCompleted / n,
                ordersOnTime / n,
                scrap / n,
                avgUtil / n,
                maxUtil / n,
                stations,
                List.copyOf(warnings));
    }
}
