package com.virtualpath.sim.scenario;

import java.util.List;

/**
 * Internal helpers shared by the immutable Scenario v1 model records.
 */
final class ModelCollections {

    private ModelCollections() {
    }

    /**
     * Returns an unmodifiable copy of the given list, preserving {@code null} so that
     * Bean Validation can report missing required arrays. Null elements are rejected
     * eagerly because Scenario v1 does not allow {@code null} array items.
     */
    static <T> List<T> immutable(List<T> values) {
        return values == null ? null : List.copyOf(values);
    }
}
