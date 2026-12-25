package com.virtualpath.sim.scenario;

import java.util.HashSet;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Equipment instance placed on a line.
 */
public record Station(
        @ValidId String id,
        @Size(min = 1, max = 200) String name,
        @NotBlank @Size(max = 128) @Pattern(regexp = ScenarioPatterns.MODEL_ID_REGEX) String modelId,
        @NotNull @Valid Transform transform,
        @NotNull @Valid Footprint footprint,
        @NotNull @Valid Process process,
        @Valid Buffer buffer,
        List<@NotBlank @Size(max = 64) String> tags) {

    public Station {
        tags = ModelCollections.immutable(tags);
    }

    @JsonIgnore
    @AssertTrue(message = "tags must not contain duplicate values")
    public boolean isTagsUnique() {
        return tags == null || new HashSet<>(tags).size() == tags.size();
    }
}
