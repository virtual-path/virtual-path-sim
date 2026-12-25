package com.virtualpath.sim.scenario;

/**
 * Regular expressions defined by the Scenario v1 JSON Schema
 * ({@code contracts/schemas/scenario.v1.schema.json}).
 */
public final class ScenarioPatterns {

    /** Entity id ({@code $defs/id}): starts with a letter, up to 128 characters. */
    public static final String ID_REGEX = "^[A-Za-z][A-Za-z0-9_.-]*$";

    /** Scenario id: {@code scn_} prefix followed by letters, digits, underscores or hyphens. */
    public static final String SCENARIO_ID_REGEX = "^scn_[A-Za-z0-9][A-Za-z0-9_-]*$";

    /** Equipment library model id, optionally versioned with {@code @major.minor.patch}. */
    public static final String MODEL_ID_REGEX = "^[A-Za-z0-9][A-Za-z0-9_.-]*(@[0-9]+\\.[0-9]+\\.[0-9]+)?$";

    /** UTC ISO-8601 timestamp as required for {@code metadata.createdAt}. */
    public static final String TIMESTAMP_REGEX = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$";

    private ScenarioPatterns() {
    }
}
