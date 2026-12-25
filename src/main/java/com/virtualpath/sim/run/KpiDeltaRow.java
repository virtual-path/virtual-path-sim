package com.virtualpath.sim.run;

import java.util.List;

/**
 * One row of the scalar KPI delta table: the KPI name, the baseline run's value and one cell per
 * run in request order.
 */
public record KpiDeltaRow(String kpi, double baseline, List<KpiValue> values) {

    public KpiDeltaRow {
        values = values == null ? List.of() : List.copyOf(values);
    }
}
