package com.virtualpath.sim.des;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * One simulation event ({@code contracts/schemas/sim-event.v1.schema.json}).
 *
 * <p>Field names and order follow SimEvent v1 exactly; {@code null} optional fields are omitted
 * from JSON (so no extra top level keys ever appear). {@code state} is always set for
 * {@code machine.state} events and {@code orderId} for {@code order.done} events.</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"t", "type", "entityId", "entityType", "state", "orderId", "productId", "stationId", "data"})
public record SimEvent(
        double t,
        String type,
        String entityId,
        String entityType,
        String state,
        String orderId,
        String productId,
        String stationId,
        Map<String, Object> data) {

    public static final String JOB_ARRIVE = "job.arrive";
    public static final String JOB_START = "job.start";
    public static final String JOB_FINISH = "job.finish";
    public static final String MACHINE_STATE = "machine.state";
    public static final String BUFFER_PUSH = "buffer.push";
    public static final String BUFFER_POP = "buffer.pop";
    public static final String ORDER_DONE = "order.done";
    public static final String SHIFT_CHANGE = "shift.change";

    public static final String ENTITY_JOB = "job";
    public static final String ENTITY_MACHINE = "machine";
    public static final String ENTITY_BUFFER = "buffer";
    public static final String ENTITY_ORDER = "order";
    public static final String ENTITY_SHIFT = "shift";

    public SimEvent {
        data = data == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(data));
    }

    /**
     * Factory for events without a free-form payload.
     */
    public static SimEvent of(double t, String type, String entityId, String entityType,
            String state, String orderId, String productId, String stationId) {
        return new SimEvent(t, type, entityId, entityType, state, orderId, productId, stationId, null);
    }
}
