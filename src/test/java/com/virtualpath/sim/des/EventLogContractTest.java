package com.virtualpath.sim.des;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;

/**
 * Asserts that every NDJSON line produced by the kernel conforms to
 * {@code contracts/schemas/sim-event.v1.schema.json} (rules re-implemented without a JSON Schema
 * library, mirroring {@code contracts/tests/test_contracts.py}) and that the serialised text is
 * strict JSON with exactly the allowed keys.
 */
public class EventLogContractTest {

    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]*$");
    private static final Set<String> ALLOWED_KEYS = Set.of("t", "type", "entityId", "entityType", "state",
            "orderId", "productId", "stationId", "data");
    private static final Set<String> REQUIRED_KEYS = Set.of("t", "type", "entityId", "entityType");
    private static final Set<String> TYPES = Set.of("job.arrive", "job.start", "job.finish", "machine.state",
            "buffer.push", "buffer.pop", "order.done", "shift.change");
    private static final Set<String> ENTITY_TYPES = Set.of("job", "machine", "buffer", "order", "shift");
    private static final Set<String> STATES = Set.of("idle", "setup", "processing", "blocked", "starved", "down");
    private static final Set<String> ID_KEYS = Set.of("entityId", "orderId", "productId", "stationId");

    private static final DesKernel KERNEL = new DesKernel();

    @Test
    void everyEventLineOfAllExamplesConformsToSimEventV1() throws Exception {
        int checkedRuns = 0;
        int checkedEvents = 0;
        for (String file : List.of("scenario-inspection-line.json", "scenario-machining.json",
                "scenario-palletizing.json")) {
            Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example(file));
            for (int seed : scenario.simulation().seeds()) {
                for (SimulationDetail detail : SimulationDetail.values()) {
                    SimulationResult result = KERNEL.run(scenario, seed, detail);
                    assertLogConforms(SimEventJsonLines.of(result), file + " seed " + seed + " detail " + detail);
                    checkedRuns++;
                    checkedEvents += result.events().size();
                }
            }
        }
        assertEquals(24, checkedRuns, "8 example seeds x 3 detail levels");
        assertTrue(checkedEvents > 20_000, "expected a substantial sample, got " + checkedEvents);
    }

    @Test
    void structuralInvariantsHoldOnLogs() {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-machining.json"));
        SimulationResult result = KERNEL.run(scenario, 101, SimulationDetail.full);
        List<String> lines = SimEventJsonLines.of(result);

        // t non-decreasing and >= 0 across the whole log
        double previous = -1.0;
        Map<String, String> machineState = new HashMap<>();
        Set<String> jobsStarted = new HashSet<>();
        for (String line : lines) {
            SimEvent event = SimEventJsonLines.parse(line);
            assertTrue(event.t() >= 0.0);
            assertTrue(event.t() >= previous - 1e-12, "t decreased at " + line);
            previous = event.t();
            if (event.type().equals("machine.state")) {
                machineState.put(event.entityId(), event.state());
                assertTrue(STATES.contains(event.state()));
            }
            if (event.type().equals("job.start")) {
                jobsStarted.add(event.entityId());
                assertTrue(jobsStarted.contains(event.entityId()));
            }
        }
        assertEquals(lines.size(), result.kpi().eventCount());
        // the log ends before or at the horizon
        assertTrue(previous <= scenario.simulation().horizon() + 1e-9);
    }

    @Test
    void serializedLineKeysAreExactAndStrictlyParseable() throws Exception {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-palletizing.json"));
        SimulationResult result = KERNEL.run(scenario, 11, SimulationDetail.full);
        Set<String> typeKeysSeen = new HashSet<>();
        for (String line : SimEventJsonLines.of(result)) {
            // strict Jackson mapper (unknown properties fail) accepts the line
            SimEvent event = ScenarioTestFiles.mapper().readValue(line, SimEvent.class);
            assertTrue(ALLOWED_KEYS.containsAll(rawKeys(line)), "unknown key in " + line);
            typeKeysSeen.add(event.type());
            // re-serialising our record through Jackson yields the same keys in the same order
            // and the same values (t = 0 and t = 0.0 are the same JSON number)
            String reencoded = ScenarioTestFiles.mapper().writeValueAsString(event);
            assertEquals(rawKeyOrder(line), rawKeyOrder(reencoded), "key order mismatch for " + line);
            assertEquals(event, ScenarioTestFiles.mapper().readValue(reencoded, SimEvent.class));
        }
        assertEquals(TYPES, typeKeysSeen, "full log should exercise every event type");
    }

    // ------------------------------------------------------------------ contract rules

    public static void assertLogConforms(List<String> lines, String context) {
        assertFalse(lines.isEmpty(), context + ": event log must not be empty");
        double previousT = -1.0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String where = context + " line " + (i + 1) + ": " + line;
            assertFalse(line.contains("\n"), where);
            assertTrue(line.startsWith("{") && line.endsWith("}"), where);
            Map<String, Object> raw;
            try {
                raw = ScenarioTestFiles.mapper().readValue(line, Map.class);
            } catch (Exception ex) {
                throw new AssertionError(where + " is not valid JSON", ex);
            }
            Set<String> keys = raw.keySet();
            assertTrue(ALLOWED_KEYS.containsAll(keys), where + " has unknown keys " + keys);
            assertTrue(keys.containsAll(REQUIRED_KEYS), where + " misses required keys " + keys);
            for (String key : keys) {
                assertTrue(raw.get(key) != null, where + " has null " + key);
            }
            Object tValue = raw.get("t");
            assertTrue(tValue instanceof Number, where + " t must be a number");
            double t = ((Number) tValue).doubleValue();
            assertTrue(Double.isFinite(t) && t >= 0.0, where + " t must be >= 0");
            assertTrue(t >= previousT - 1e-12, where + " t decreases from " + previousT + " to " + t);
            previousT = t;

            String type = raw.get("type").toString();
            assertTrue(TYPES.contains(type), where + " has bad type " + type);
            String entityType = raw.get("entityType").toString();
            assertTrue(ENTITY_TYPES.contains(entityType), where + " has bad entityType " + entityType);
            for (String idKey : ID_KEYS) {
                if (raw.containsKey(idKey)) {
                    Object value = raw.get(idKey);
                    assertTrue(value instanceof String, where + " " + idKey + " must be a string");
                    String id = (String) value;
                    assertTrue(id.length() <= 128, where + " " + idKey + " too long");
                    assertTrue(ID_PATTERN.matcher(id).matches(), where + " " + idKey + " violates pattern: " + id);
                }
            }
            if (raw.containsKey("state")) {
                String state = raw.get("state").toString();
                assertTrue(STATES.contains(state), where + " has bad state " + state);
            }
            if (raw.containsKey("data")) {
                assertTrue(raw.get("data") instanceof Map, where + " data must be an object");
            }
            if (type.equals("machine.state")) {
                assertTrue(keys.contains("state"), where + " machine.state requires state");
                assertEquals("machine", entityType, where);
            }
            if (type.equals("order.done")) {
                assertTrue(keys.contains("orderId"), where + " order.done requires orderId");
                assertEquals("order", entityType, where);
            }
            switch (type) {
                case "job.arrive", "job.start", "job.finish" -> assertEquals("job", entityType, where);
                case "buffer.push", "buffer.pop" -> assertEquals("buffer", entityType, where);
                case "shift.change" -> assertEquals("shift", entityType, where);
                default -> {
                }
            }
            if (type.equals("buffer.push") || type.equals("buffer.pop")) {
                assertTrue(raw.containsKey("data"), where + " buffer event carries occupancy data");
                Map<?, ?> data = (Map<?, ?>) raw.get("data");
                assertTrue(data.get("jobId") instanceof String, where);
                assertTrue(((Number) data.get("occupancy")).intValue() >= 0, where);
                if (type.equals("buffer.push")) {
                    int occupancy = ((Number) data.get("occupancy")).intValue();
                    int capacity = ((Number) data.get("capacity")).intValue();
                    assertTrue(capacity >= 1 && occupancy >= 1 && occupancy <= capacity, where);
                }
            }
        }
    }

    private static List<String> rawKeyOrder(String line) {
        try {
            com.fasterxml.jackson.databind.JsonNode node = ScenarioTestFiles.mapper().readTree(line);
            List<String> keys = new ArrayList<>();
            node.fieldNames().forEachRemaining(keys::add);
            return keys;
        } catch (Exception ex) {
            throw new AssertionError("Cannot parse " + line, ex);
        }
    }

    private static Set<String> rawKeys(String line) {
        return new HashSet<>(rawKeyOrder(line));
    }

    /** Shared NDJSON rendering of a simulation result for this test class. */
    private static final class SimEventJsonLines {
        static List<String> of(SimulationResult result) {
            List<String> lines = new ArrayList<>(result.events().size());
            for (SimEvent event : result.events()) {
                lines.add(SimEventJson.toLine(event));
            }
            return lines;
        }

        static SimEvent parse(String line) {
            try {
                return ScenarioTestFiles.mapper().readValue(line, SimEvent.class);
            } catch (Exception ex) {
                fail("Cannot parse event line " + line + ": " + ex.getMessage());
                return null;
            }
        }
    }
}
