package com.virtualpath.sim.run;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.virtualpath.sim.des.SimEvent;

/**
 * Immutable filter for NDJSON event logs served by {@code GET /api/v1/sim-runs/{runId}/events}.
 *
 * <p>All supplied criteria are combined with AND:</p>
 * <ul>
 *   <li>{@code from} / {@code to}: simulation time window {@code from <= t < to} ({@code from}
 *       inclusive, {@code to} exclusive)</li>
 *   <li>{@code stationId}: matches the event's {@code stationId}, or {@code entityId == stationId},
 *       or a buffer entity whose id starts with {@code stationId + "."} (e.g. {@code st_10.in})</li>
 *   <li>{@code entityType}: exact SimEvent v1 entity type ({@code job}, {@code machine},
 *       {@code buffer}, {@code order}, {@code shift})</li>
 *   <li>{@code types}: subset of SimEvent v1 event types</li>
 *   <li>{@code limit}: maximum number of matching NDJSON lines to emit ({@code 0} emits nothing)</li>
 * </ul>
 *
 * <p>An empty filter ({@link #none()}) is inactive and matches every event.</p>
 */
public final class EventLogFilter {

    /** Allowed {@code entityType} values (SimEvent v1). */
    public static final Set<String> ENTITY_TYPES = Set.of(
            SimEvent.ENTITY_JOB,
            SimEvent.ENTITY_MACHINE,
            SimEvent.ENTITY_BUFFER,
            SimEvent.ENTITY_ORDER,
            SimEvent.ENTITY_SHIFT);

    /** Allowed {@code types} values (SimEvent v1 event type enum). */
    public static final Set<String> EVENT_TYPES = Set.of(
            SimEvent.JOB_ARRIVE,
            SimEvent.JOB_START,
            SimEvent.JOB_FINISH,
            SimEvent.MACHINE_STATE,
            SimEvent.BUFFER_PUSH,
            SimEvent.BUFFER_POP,
            SimEvent.ORDER_DONE,
            SimEvent.SHIFT_CHANGE);

    public static final String ENTITY_TYPE_LIST = "job, machine, buffer, order, shift";
    public static final String EVENT_TYPE_LIST =
            "job.arrive, job.start, job.finish, machine.state, buffer.push, buffer.pop, order.done, shift.change";

    private static final EventLogFilter NONE = new EventLogFilter(null, null, null, null, null, null);

    private final Double from;
    private final Double to;
    private final String stationId;
    private final String entityType;
    private final Set<String> types;
    private final Integer limit;

    private EventLogFilter(Double from, Double to, String stationId, String entityType, Set<String> types,
            Integer limit) {
        this.from = from;
        this.to = to;
        this.stationId = stationId;
        this.entityType = entityType;
        this.types = types;
        this.limit = limit;
    }

    /**
     * Filter that selects the whole log unchanged.
     */
    public static EventLogFilter none() {
        return NONE;
    }

    /**
     * Builds a validated filter from raw query parameter values ({@code null} means "not supplied").
     *
     * @throws EventFilterException if any parameter is semantically invalid
     */
    public static EventLogFilter of(Double from, Double to, String stationId, String entityType, String types,
            Integer limit) {
        Double checkedFrom = from;
        Double checkedTo = to;
        if (checkedFrom != null && !Double.isFinite(checkedFrom)) {
            throw new EventFilterException("from must be a finite number of simulation seconds.");
        }
        if (checkedTo != null && !Double.isFinite(checkedTo)) {
            throw new EventFilterException("to must be a finite number of simulation seconds.");
        }
        if (checkedFrom != null && checkedTo != null && checkedFrom > checkedTo) {
            throw new EventFilterException("from must not be greater than to.");
        }

        String checkedStationId = stationId;
        if (checkedStationId != null) {
            checkedStationId = checkedStationId.trim();
            if (checkedStationId.isEmpty()) {
                throw new EventFilterException("stationId must not be blank.");
            }
        }

        String checkedEntityType = entityType;
        if (checkedEntityType != null) {
            checkedEntityType = checkedEntityType.trim();
            if (!ENTITY_TYPES.contains(checkedEntityType)) {
                throw new EventFilterException("Unsupported entityType '" + entityType
                        + "'; expected one of: " + ENTITY_TYPE_LIST + ".");
            }
        }

        Set<String> checkedTypes = null;
        if (types != null) {
            Set<String> parsed = new LinkedHashSet<>();
            if (!types.isBlank()) {
                for (String token : types.split(",", -1)) {
                    String type = token.trim();
                    if (type.isEmpty()) {
                        throw new EventFilterException("types must be a comma-separated list of event types without empty entries.");
                    }
                    if (!EVENT_TYPES.contains(type)) {
                        throw new EventFilterException("Unsupported event type '" + type
                                + "' in types; expected a subset of: " + EVENT_TYPE_LIST + ".");
                    }
                    parsed.add(type);
                }
            }
            if (parsed.isEmpty()) {
                throw new EventFilterException("types must list at least one event type; expected a subset of: "
                        + EVENT_TYPE_LIST + ".");
            }
            checkedTypes = Set.copyOf(parsed);
        }

        if (limit != null && limit < 0) {
            throw new EventFilterException("limit must be greater than or equal to 0.");
        }

        if (checkedFrom == null && checkedTo == null && checkedStationId == null && checkedEntityType == null
                && checkedTypes == null && limit == null) {
            return NONE;
        }
        return new EventLogFilter(checkedFrom, checkedTo, checkedStationId, checkedEntityType, checkedTypes, limit);
    }

    public Double from() {
        return from;
    }

    public Double to() {
        return to;
    }

    public String stationId() {
        return stationId;
    }

    public String entityType() {
        return entityType;
    }

    public Set<String> types() {
        return types;
    }

    public Integer limit() {
        return limit;
    }

    /**
     * {@code true} when at least one criterion is set, i.e. the log must be filtered line by line.
     */
    public boolean isActive() {
        return from != null || to != null || stationId != null || entityType != null || types != null || limit != null;
    }

    /**
     * Tests an already-deserialised event.
     */
    public boolean matches(SimEvent event) {
        Objects.requireNonNull(event, "event");
        return matches(event.t(), event.type(), event.entityId(), event.entityType(), event.stationId());
    }

    /**
     * Tests one parsed NDJSON line ({@code t}, {@code type}, {@code entityId}, {@code entityType},
     * {@code stationId}); missing or non-numeric fields never satisfy a set bound.
     */
    public boolean matches(JsonNode event) {
        if (event == null || !event.isObject()) {
            return false;
        }
        JsonNode t = event.get("t");
        double time = t != null && t.isNumber() ? t.asDouble() : Double.NaN;
        return matches(time, text(event, "type"), text(event, "entityId"), text(event, "entityType"),
                text(event, "stationId"));
    }

    private boolean matches(double t, String type, String entityId, String eventEntityType, String eventStationId) {
        if (from != null && !(t >= from)) {
            return false;
        }
        if (to != null && !(t < to)) {
            return false;
        }
        if (entityType != null && !entityType.equals(eventEntityType)) {
            return false;
        }
        if (types != null && !types.contains(type)) {
            return false;
        }
        if (stationId != null && !matchesStation(entityId, eventEntityType, eventStationId)) {
            return false;
        }
        return true;
    }

    private boolean matchesStation(String entityId, String eventEntityType, String eventStationId) {
        if (stationId.equals(eventStationId) || stationId.equals(entityId)) {
            return true;
        }
        return SimEvent.ENTITY_BUFFER.equals(eventEntityType)
                && entityId != null
                && entityId.startsWith(stationId + ".");
    }

    private static String text(JsonNode event, String field) {
        JsonNode value = event.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
