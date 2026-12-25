package com.virtualpath.sim.scenario;

import java.util.HashSet;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Product routed through an ordered list of stations, with optional per-unit material ids.
 */
public record Product(
        @ValidId String id,
        @Size(min = 1, max = 200) String name,
        @NotNull @Size(min = 1) List<@ValidId String> route,
        List<@NotBlank @Size(max = 64) String> bom) {

    public Product {
        route = ModelCollections.immutable(route);
        bom = ModelCollections.immutable(bom);
    }

    @JsonIgnore
    @AssertTrue(message = "bom must not contain duplicate material ids")
    public boolean isBomUnique() {
        return bom == null || new HashSet<>(bom).size() == bom.size();
    }
}
