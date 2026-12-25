package com.virtualpath.sim.run;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;

import org.springframework.stereotype.Service;

/**
 * Builds A/B (or N-way) comparisons of persisted runs: per-run aggregate KPIs, scalar KPI deltas
 * and a per-station utilization table, all relative to the first run (the baseline).
 *
 * <p>Delta math: {@code absolute = value - baseline}; {@code percentage = absolute / baseline * 100}
 * (omitted when {@code baseline == 0}). Baseline cells carry delta 0 and percentage 0. Ordering is
 * deterministic: runs follow the request order, KPI rows follow a fixed KPI order and station rows
 * are sorted by station id ascending.</p>
 */
@Service
public class ComparisonService {

    private record ScalarKpi(String name, ToDoubleFunction<KpiAggregate> extractor) {
    }

    private static final List<ScalarKpi> SCALAR_KPIS = List.of(
            new ScalarKpi("throughputUnits", KpiAggregate::throughputUnits),
            new ScalarKpi("leadTimeAvgSec", KpiAggregate::leadTimeAvgSec),
            new ScalarKpi("leadTimeP95Sec", KpiAggregate::leadTimeP95Sec),
            new ScalarKpi("onTimeRate", KpiAggregate::onTimeRate),
            new ScalarKpi("ordersCompleted", KpiAggregate::ordersCompleted),
            new ScalarKpi("ordersOnTime", KpiAggregate::ordersOnTime),
            new ScalarKpi("scrapUnits", KpiAggregate::scrapUnits),
            new ScalarKpi("averageUtilization", KpiAggregate::averageUtilization),
            new ScalarKpi("maximumUtilization", KpiAggregate::maximumUtilization));

    private final RunStore runStore;

    public ComparisonService(RunStore runStore) {
        this.runStore = runStore;
    }

    /**
     * Compares the requested runs against the first one.
     *
     * @throws ComparisonRequestException if the run ids are not distinct (400)
     * @throws RunNotFoundException if any run id is unknown (404)
     */
    public ComparisonResult compare(ComparisonRequest request) {
        List<String> runIds = request == null ? null : request.runIds();
        if (runIds == null || runIds.size() < 2) {
            throw new ComparisonRequestException("At least two runIds are required for a comparison.");
        }
        if (new HashSet<>(runIds).size() != runIds.size()) {
            throw new ComparisonRequestException("runIds must be distinct.");
        }
        List<SimRunRecord> records = new ArrayList<>(runIds.size());
        for (String runId : runIds) {
            records.add(runStore.findById(runId).orElseThrow(() -> new RunNotFoundException(runId)));
        }
        SimRunRecord baseline = records.get(0);
        KpiAggregate baselineAggregate = baseline.aggregate();

        List<RunAggregateView> runs = records.stream()
                .map(run -> new RunAggregateView(run.runId(), run.scenarioId(), run.createdAt(), run.detail(),
                        run.seeds(), run.aggregate()))
                .toList();

        List<KpiDeltaRow> kpiRows = new ArrayList<>(SCALAR_KPIS.size());
        for (ScalarKpi scalar : SCALAR_KPIS) {
            double baseValue = scalar.extractor().applyAsDouble(baselineAggregate);
            List<KpiValue> values = new ArrayList<>(records.size());
            for (SimRunRecord record : records) {
                double value = scalar.extractor().applyAsDouble(record.aggregate());
                double delta = value - baseValue;
                Double percentage;
                if (record == baseline) {
                    percentage = 0.0;
                } else {
                    percentage = baseValue != 0.0 ? delta / baseValue * 100.0 : null;
                }
                values.add(new KpiValue(record.runId(), value, delta, percentage));
            }
            kpiRows.add(new KpiDeltaRow(scalar.name(), baseValue, values));
        }

        Map<String, Double> baselineStations = new LinkedHashMap<>();
        for (StationAggregate station : baselineAggregate.stations()) {
            baselineStations.put(station.stationId(), station.utilization());
        }
        Set<String> stationIds = new TreeSet<>(baselineStations.keySet());
        for (SimRunRecord record : records) {
            for (StationAggregate station : record.aggregate().stations()) {
                stationIds.add(station.stationId());
            }
        }
        List<StationUtilizationRow> stationRows = new ArrayList<>(stationIds.size());
        for (String stationId : stationIds) {
            Double baselineUtilization = baselineStations.get(stationId);
            List<StationUtilizationCell> cells = new ArrayList<>(records.size());
            for (SimRunRecord record : records) {
                Double utilization = utilizationOf(record.aggregate(), stationId);
                Double delta = null;
                Double percentage = null;
                if (utilization != null && baselineUtilization != null) {
                    delta = utilization - baselineUtilization;
                    if (record == baseline) {
                        percentage = 0.0;
                    } else {
                        percentage = baselineUtilization != 0.0 ? delta / baselineUtilization * 100.0 : null;
                    }
                }
                cells.add(new StationUtilizationCell(record.runId(), utilization, delta, percentage));
            }
            stationRows.add(new StationUtilizationRow(stationId, baselineUtilization, cells));
        }

        return new ComparisonResult(baseline.runId(), runIds, runs, kpiRows, stationRows);
    }

    private static Double utilizationOf(KpiAggregate aggregate, String stationId) {
        for (StationAggregate station : aggregate.stations()) {
            if (station.stationId().equals(stationId)) {
                return station.utilization();
            }
        }
        return null;
    }
}
