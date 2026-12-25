package com.virtualpath.sim.api;

import com.virtualpath.sim.scenario.Line;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.Zone;

/**
 * Lightweight scenario description returned by {@code GET /api/v1/scenarios}.
 */
public record ScenarioSummary(
        String scenarioId,
        String name,
        int zones,
        int stations,
        int products,
        int orders) {

    public static ScenarioSummary from(Scenario scenario) {
        int zoneCount = 0;
        int stationCount = 0;
        if (scenario.zones() != null) {
            zoneCount = scenario.zones().size();
            for (Zone zone : scenario.zones()) {
                if (zone == null || zone.lines() == null) {
                    continue;
                }
                for (Line line : zone.lines()) {
                    if (line != null && line.stations() != null) {
                        stationCount += line.stations().size();
                    }
                }
            }
        }
        int productCount = scenario.products() == null ? 0 : scenario.products().size();
        int orderCount = scenario.orders() == null ? 0 : scenario.orders().size();
        return new ScenarioSummary(
                scenario.scenarioId(),
                scenario.name(),
                zoneCount,
                stationCount,
                productCount,
                orderCount);
    }
}
