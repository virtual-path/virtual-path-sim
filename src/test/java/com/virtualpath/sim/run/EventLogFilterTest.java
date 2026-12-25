package com.virtualpath.sim.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimEventJson;
import com.virtualpath.sim.support.ScenarioTestFiles;

class EventLogFilterTest {

    private static final ObjectMapper MAPPER = ScenarioTestFiles.mapper();

    private static SimEvent event(double t, String type, String entityId, String entityType, String stationId) {
        return SimEvent.of(t, type, entityId, entityType, null, null, null, stationId);
    }

    private static SimEvent machineState(double t, String stationId) {
        return new SimEvent(t, SimEvent.MACHINE_STATE, stationId, SimEvent.ENTITY_MACHINE, "processing",
                null, null, null, null);
    }

    private static SimEvent bufferPush(double t, String stationId, String which) {
        return new SimEvent(t, SimEvent.BUFFER_PUSH, stationId + "." + which, SimEvent.ENTITY_BUFFER, null,
                "wo_1", "p_A", stationId, null);
    }

    private static JsonNode json(SimEvent event) throws Exception {
        return MAPPER.readTree(SimEventJson.toLine(event));
    }

    @Test
    void noneIsInactiveAndMatchesEverything() {
        EventLogFilter filter = EventLogFilter.none();
        assertFalse(filter.isActive());
        assertNull(filter.from());
        assertNull(filter.to());
        assertNull(filter.limit());
        assertTrue(filter.matches(event(0.0, SimEvent.SHIFT_CHANGE, "shift_1", SimEvent.ENTITY_SHIFT, null)));
        assertTrue(filter.matches(event(5.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(filter.matches(machineState(7.5, "st_10")));
    }

    @Test
    void emptyParametersProduceTheInactiveFilter() {
        EventLogFilter filter = EventLogFilter.of(null, null, null, null, null, null);
        assertFalse(filter.isActive());
    }

    @Test
    void timeWindowIsInclusiveFromAndExclusiveTo() {
        EventLogFilter window = EventLogFilter.of(5.0, 10.0, null, null, null, null);
        assertTrue(window.isActive());
        assertFalse(window.matches(event(4.999, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(window.matches(event(5.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(window.matches(event(9.999, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(window.matches(event(10.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(window.matches(event(10.001, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));

        // from only: t >= from
        EventLogFilter fromOnly = EventLogFilter.of(5.0, null, null, null, null, null);
        assertFalse(fromOnly.matches(event(4.9, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(fromOnly.matches(event(5.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(fromOnly.matches(event(500.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));

        // to only: t < to
        EventLogFilter toOnly = EventLogFilter.of(null, 5.0, null, null, null, null);
        assertTrue(toOnly.matches(event(0.0, SimEvent.SHIFT_CHANGE, "shift_1", SimEvent.ENTITY_SHIFT, null)));
        assertTrue(toOnly.matches(event(4.999, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(toOnly.matches(event(5.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));

        // from == to is allowed and matches nothing
        EventLogFilter empty = EventLogFilter.of(5.0, 5.0, null, null, null, null);
        assertTrue(empty.isActive());
        assertFalse(empty.matches(event(5.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
    }

    @Test
    void stationIdMatchesStationFieldEntityIdAndBufferEntityPrefix() {
        EventLogFilter filter = EventLogFilter.of(null, null, "st_10", null, null, null);
        assertTrue(filter.matches(event(1.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        // machine.state has entityId == stationId and no stationId field
        assertTrue(filter.matches(machineState(2.0, "st_10")));
        // buffer entity ids are prefixed "<stationId>."
        assertTrue(filter.matches(bufferPush(3.0, "st_10", "in")));
        assertTrue(filter.matches(bufferPush(4.0, "st_10", "out")));
        // a buffer without stationId still matches through the entity id prefix
        assertTrue(filter.matches(new SimEvent(4.5, SimEvent.BUFFER_POP, "st_10.out", SimEvent.ENTITY_BUFFER,
                null, null, null, null, null)));

        // dot boundary: st_1 must not match st_10 or st_10.in
        EventLogFilter shorter = EventLogFilter.of(null, null, "st_1", null, null, null);
        assertFalse(shorter.matches(event(1.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(shorter.matches(bufferPush(3.0, "st_10", "in")));
        assertFalse(shorter.matches(machineState(2.0, "st_10")));
        assertTrue(shorter.matches(bufferPush(3.0, "st_1", "in")));

        // unrelated station
        assertFalse(filter.matches(event(1.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_20")));
        assertFalse(filter.matches(event(1.0, SimEvent.ORDER_DONE, "wo_1", SimEvent.ENTITY_ORDER, null)));
        // non-buffer entity ids that merely start with the prefix do not match
        assertFalse(filter.matches(event(1.0, SimEvent.JOB_ARRIVE, "st_10.job", SimEvent.ENTITY_JOB, "st_20")));
    }

    @Test
    void entityTypeAndTypesSelectTheMatchingEvents() {
        EventLogFilter jobs = EventLogFilter.of(null, null, null, "job", null, null);
        assertTrue(jobs.matches(event(1.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertTrue(jobs.matches(event(2.0, SimEvent.JOB_START, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(jobs.matches(machineState(2.0, "st_10")));
        assertFalse(jobs.matches(bufferPush(3.0, "st_10", "in")));
        assertFalse(jobs.matches(event(4.0, SimEvent.ORDER_DONE, "wo_1", SimEvent.ENTITY_ORDER, null)));
        assertFalse(jobs.matches(event(0.0, SimEvent.SHIFT_CHANGE, "shift_1", SimEvent.ENTITY_SHIFT, null)));

        EventLogFilter types = EventLogFilter.of(null, null, null, null, "order.done, shift.change", null);
        assertEquals(Set.of("order.done", "shift.change"), types.types());
        assertTrue(types.matches(event(4.0, SimEvent.ORDER_DONE, "wo_1", SimEvent.ENTITY_ORDER, null)));
        assertTrue(types.matches(event(0.0, SimEvent.SHIFT_CHANGE, "shift_1", SimEvent.ENTITY_SHIFT, null)));
        assertFalse(types.matches(event(1.0, SimEvent.JOB_ARRIVE, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        assertFalse(types.matches(machineState(2.0, "st_10")));
        assertFalse(types.matches(bufferPush(3.0, "st_10", "in")));
    }

    @Test
    void allCriteriaAreCombinedWithAnd() {
        EventLogFilter filter = EventLogFilter.of(2.0, 8.0, "st_10", "machine", "machine.state", 3);
        assertTrue(filter.isActive());
        assertEquals(3, filter.limit());
        assertTrue(filter.matches(machineState(2.0, "st_10")));
        assertTrue(filter.matches(machineState(7.999, "st_10")));
        // each single criterion fails in turn
        assertFalse(filter.matches(machineState(1.999, "st_10")));
        assertFalse(filter.matches(machineState(8.0, "st_10")));
        assertFalse(filter.matches(machineState(3.0, "st_20")));
        assertFalse(filter.matches(event(3.0, SimEvent.JOB_START, "job_1", SimEvent.ENTITY_JOB, "st_10")));
        // right type and station but wrong entityType
        assertFalse(filter.matches(event(3.0, SimEvent.MACHINE_STATE, "st_10", SimEvent.ENTITY_ORDER, "st_10")));
    }

    @Test
    void limitDoesNotAffectPerEventMatching() {
        EventLogFilter limitOnly = EventLogFilter.of(null, null, null, null, null, 0);
        assertTrue(limitOnly.isActive());
        assertEquals(0, limitOnly.limit());
        assertTrue(limitOnly.matches(event(0.0, SimEvent.SHIFT_CHANGE, "shift_1", SimEvent.ENTITY_SHIFT, null)));
    }

    @Test
    void matchesJsonNodesIncludingMissingFields() throws Exception {
        EventLogFilter station = EventLogFilter.of(null, null, "st_10", null, null, null);
        assertTrue(station.matches(json(bufferPush(3.0, "st_10", "in"))));
        assertTrue(station.matches(json(machineState(2.0, "st_10"))));
        assertFalse(station.matches(json(machineState(2.0, "st_20"))));

        EventLogFilter window = EventLogFilter.of(1.0, 3.0, null, null, "buffer.push", null);
        assertTrue(window.matches(json(bufferPush(1.0, "st_10", "in"))));
        assertFalse(window.matches(json(bufferPush(3.0, "st_10", "in"))));
        assertFalse(window.matches(json(machineState(2.0, "st_10"))));

        // missing t cannot satisfy a time bound
        assertFalse(window.matches(MAPPER.readTree("{\"type\":\"buffer.push\"}")));
        assertFalse(window.matches(MAPPER.readTree("[]")));
        // without a time bound a line without t still goes through the remaining criteria
        assertTrue(EventLogFilter.none().matches(MAPPER.readTree("{\"type\":\"x\"}")));
    }

    @Test
    void invalidFilterParametersAreRejected() {
        EventFilterException nonFiniteFrom = assertThrows(EventFilterException.class,
                () -> EventLogFilter.of(Double.NaN, null, null, null, null, null));
        assertEquals("from must be a finite number of simulation seconds.", nonFiniteFrom.getMessage());
        assertThrows(EventFilterException.class, () -> EventLogFilter.of(null, Double.POSITIVE_INFINITY, null, null, null, null));
        EventFilterException reversed = assertThrows(EventFilterException.class,
                () -> EventLogFilter.of(10.0, 5.0, null, null, null, null));
        assertEquals("from must not be greater than to.", reversed.getMessage());

        assertThrows(EventFilterException.class, () -> EventLogFilter.of(null, null, "  ", null, null, null));
        EventFilterException entityType = assertThrows(EventFilterException.class,
                () -> EventLogFilter.of(null, null, null, "robot", null, null));
        assertTrue(entityType.getMessage().contains("Unsupported entityType 'robot'"));
        assertTrue(entityType.getMessage().contains("job, machine, buffer, order, shift"));

        EventFilterException badType = assertThrows(EventFilterException.class,
                () -> EventLogFilter.of(null, null, null, null, "job.arrive,boom", null));
        assertTrue(badType.getMessage().contains("Unsupported event type 'boom' in types"));
        assertThrows(EventFilterException.class, () -> EventLogFilter.of(null, null, null, null, "job.arrive,,job.start", null));
        assertThrows(EventFilterException.class, () -> EventLogFilter.of(null, null, null, null, "", null));
        assertThrows(EventFilterException.class, () -> EventLogFilter.of(null, null, null, null, " ", null));

        EventFilterException negativeLimit = assertThrows(EventFilterException.class,
                () -> EventLogFilter.of(null, null, null, null, null, -1));
        assertEquals("limit must be greater than or equal to 0.", negativeLimit.getMessage());
    }

    @Test
    void allKnownEventTypesAndEntityTypesAreAccepted() {
        for (String type : EventLogFilter.EVENT_TYPES) {
            EventLogFilter filter = EventLogFilter.of(null, null, null, null, type, null);
            assertEquals(Set.of(type), filter.types());
        }
        for (String entityType : EventLogFilter.ENTITY_TYPES) {
            EventLogFilter filter = EventLogFilter.of(null, null, null, entityType, null, null);
            assertEquals(entityType, filter.entityType());
        }
        assertEquals(8, EventLogFilter.EVENT_TYPES.size());
        assertEquals(5, EventLogFilter.ENTITY_TYPES.size());
        // duplicates and whitespace in types are tolerated
        EventLogFilter duplicated = EventLogFilter.of(null, null, null, null, " job.arrive , job.start,job.arrive ", null);
        assertEquals(Set.of("job.arrive", "job.start"), duplicated.types());
        // stationId is trimmed
        assertEquals("st_10", EventLogFilter.of(null, null, " st_10 ", null, null, null).stationId());
    }
}
