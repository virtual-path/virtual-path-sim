package com.virtualpath.sim.scenario;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Whole-plant scenario, Scenario v1 ({@code contracts/schemas/scenario.v1.schema.json}).
 *
 * <p>Schema-level constraints are expressed with Bean Validation annotations and enforced
 * at the REST boundary. Semantic rules (overlap, clearance, reachability, shifts, ...)
 * are checked separately by {@code com.virtualpath.sim.validation.ScenarioValidator}.</p>
 */
public record Scenario(
        @NotBlank @Pattern(regexp = "1\\.0", message = "must be \"1.0\"") String schemaVersion,
        @NotBlank @Size(max = 128)
        @Pattern(regexp = ScenarioPatterns.SCENARIO_ID_REGEX, message = "must match ^scn_[A-Za-z0-9][A-Za-z0-9_-]*$")
        String scenarioId,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 4000) String description,
        @NotNull @Valid Units units,
        @NotNull @Size(min = 1) @Valid List<Zone> zones,
        @NotNull @Size(min = 1) @Valid List<Product> products,
        @NotNull @Valid List<Order> orders,
        @NotNull @Size(min = 1) @Valid List<Shift> shifts,
        @Valid List<Aisle> aisles,
        @Valid List<Connection> connections,
        @NotNull @Valid SimulationSettings simulation,
        @Valid Metadata metadata) {

    public Scenario {
        zones = ModelCollections.immutable(zones);
        products = ModelCollections.immutable(products);
        orders = ModelCollections.immutable(orders);
        shifts = ModelCollections.immutable(shifts);
        aisles = ModelCollections.immutable(aisles);
        connections = ModelCollections.immutable(connections);
    }
}
