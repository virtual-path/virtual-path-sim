package com.virtualpath.sim.validation;

import static com.virtualpath.sim.validation.ScenarioValidator.AISLE_WIDTH_BELOW_MIN;
import static com.virtualpath.sim.validation.ScenarioValidator.CAPACITY_INSUFFICIENT;
import static com.virtualpath.sim.validation.ScenarioValidator.CONNECTION_UNREACHABLE;
import static com.virtualpath.sim.validation.ScenarioValidator.CONNECTION_UNKNOWN_STATION;
import static com.virtualpath.sim.validation.ScenarioValidator.DISTRIBUTION_INVALID;
import static com.virtualpath.sim.validation.ScenarioValidator.DUPLICATE_ID;
import static com.virtualpath.sim.validation.ScenarioValidator.LAYOUT_CLEARANCE_VIOLATION;
import static com.virtualpath.sim.validation.ScenarioValidator.LAYOUT_FOOTPRINT_OVERLAP;
import static com.virtualpath.sim.validation.ScenarioValidator.ORDER_DUE_DATE_UNREACHABLE;
import static com.virtualpath.sim.validation.ScenarioValidator.ORDER_UNKNOWN_PRODUCT;
import static com.virtualpath.sim.validation.ScenarioValidator.PRODUCT_BOM_MISSING;
import static com.virtualpath.sim.validation.ScenarioValidator.PRODUCT_WITHOUT_ORDERS;
import static com.virtualpath.sim.validation.ScenarioValidator.ROUTE_REPEATED_STATION;
import static com.virtualpath.sim.validation.ScenarioValidator.ROUTE_UNKNOWN_STATION;
import static com.virtualpath.sim.validation.ScenarioValidator.SHIFT_BREAK_INVALID;
import static com.virtualpath.sim.validation.ScenarioValidator.SHIFT_OVERLAP;
import static com.virtualpath.sim.validation.ScenarioValidator.SHIFT_WINDOW_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.support.ScenarioTestFiles;

class ScenarioValidatorTest {

    private final ScenarioValidator validator = new ScenarioValidator();

    // ------------------------------------------------------------------ helpers

    private ValidationResult validate(ObjectNode node) {
        return validator.validate(ScenarioTestFiles.toScenario(node));
    }

    private static List<String> codes(ValidationResult result) {
        return result.violations().stream().map(Violation::code).toList();
    }

    private static Violation onlyViolation(ValidationResult result, String expectedCode) {
        assertFalse(result.valid());
        assertEquals(1, result.violations().size(),
                () -> "expected exactly one violation but got " + result.violations());
        Violation violation = result.violations().get(0);
        assertEquals(expectedCode, violation.code());
        assertEquals(Severity.error, violation.severity());
        assertNotNull(violation.message());
        assertFalse(violation.message().isBlank());
        assertNotNull(violation.fixHint());
        assertFalse(violation.fixHint().isBlank());
        assertEquals(new ValidationSummary(1, 0, 0), result.summary());
        return violation;
    }

    private static void assertHasViolation(ValidationResult result, String code, List<String> entityIds) {
        assertFalse(result.valid());
        Violation match = result.violations().stream()
                .filter(v -> v.code().equals(code) && v.entityIds().equals(entityIds))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Expected " + code + " " + entityIds + " but got " + result.violations()));
        assertEquals(Severity.error, match.severity());
    }

    // ------------------------------------------------------------------ examples

    @ParameterizedTest
    @CsvSource({
            "scenario-inspection-line.json, scn_inspection_line",
            "scenario-machining.json, scn_machining_cell",
            "scenario-palletizing.json, scn_palletizing_cell"
    })
    void exampleScenariosAreValid(String fileName, String expectedScenarioId) {
        ValidationResult result = validate(ScenarioTestFiles.example(fileName));

        assertEquals("1.0", result.schemaVersion());
        assertEquals(expectedScenarioId, result.scenarioId());
        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
        assertTrue(result.violations().isEmpty());
        assertEquals(new ValidationSummary(0, 0, 0), result.summary());
    }

    @Test
    void minimalScenarioWithoutOptionalSectionsIsValid() {
        ObjectNode minimal = ScenarioTestFiles.json("""
                {
                  "schemaVersion": "1.0",
                  "scenarioId": "scn_minimal",
                  "name": "Minimal single station cell",
                  "units": { "length": "mm", "time": "s", "upAxis": "Y" },
                  "zones": [{
                    "id": "zone_1",
                    "lines": [{
                      "id": "line_1",
                      "stations": [{
                        "id": "st_1",
                        "modelId": "eq.test@1.0.0",
                        "transform": { "pos": [0, 0, 0] },
                        "footprint": { "size": [1000, 1000] },
                        "process": { "cycleTime": { "dist": "constant", "value": 5 } }
                      }]
                    }]
                  }],
                  "products": [{ "id": "p_1", "route": ["st_1"], "bom": ["mat_1"] }],
                  "orders": [{ "id": "wo_1", "productId": "p_1", "qty": 1 }],
                  "shifts": [{ "start": 0, "end": 100 }],
                  "simulation": { "horizon": 100, "seeds": [1] }
                }
                """);

        ValidationResult result = validate(minimal);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
        assertEquals("scn_minimal", result.scenarioId());
        assertTrue(result.violations().isEmpty());
    }

    // ------------------------------------------------------------------ layout

    @Test
    void detectsFootprintOverlap() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_20"), 3000, 0, 5000);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, LAYOUT_FOOTPRINT_OVERLAP);
        assertEquals(List.of("st_10", "st_20"), violation.entityIds());
        assertEquals("Stations st_10 and st_20 footprints overlap.", violation.message());
    }

    @Test
    void detectsClearanceViolation() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_40"), 10500, 0, 5000);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, LAYOUT_CLEARANCE_VIOLATION);
        assertEquals(List.of("st_30", "st_40"), violation.entityIds());
        assertEquals("Stations st_30 and st_40 are 300 mm apart, below the required clearance of 900 mm.",
                violation.message());
        assertTrue(violation.fixHint().contains("900"));
    }

    @Test
    void gapEqualToRequiredClearanceIsValid() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // st_30 ends at x = 9000, st_40 starts at 11100 - 1200 = 9900 -> gap 900 == max(600, 900).
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_40"), 11100, 0, 5000);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
    }

    @Test
    void detectsRotatedFootprintOverlap() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // St_10 rotated 45 degrees reaches z ~ 6379; st_20 placed at z 6500 overlaps the tilted corner.
        ScenarioTestFiles.setRotY(ScenarioTestFiles.station(node, "st_10"), 45);
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_20"), 2000, 0, 6500);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, LAYOUT_FOOTPRINT_OVERLAP);
        assertEquals(List.of("st_10", "st_20"), violation.entityIds());
    }

    @Test
    void rotationCanAvoidFalseOverlap() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // Rotated 90 degrees st_10 spans x [1550, 2450]; st_20 at x = 0 spans [-600, 600] -> gap 950.
        ScenarioTestFiles.setRotY(ScenarioTestFiles.station(node, "st_10"), 90);
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_20"), 0, 0, 5000);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
    }

    // ------------------------------------------------------------------ aisles

    @Test
    void detectsAisleWidthBelowMin() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.aisle(node, "aisle_1").put("width", 1400);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, AISLE_WIDTH_BELOW_MIN);
        assertEquals(List.of("aisle_1"), violation.entityIds());
        assertEquals("Aisle aisle_1 is 1400 mm wide but requires at least 1500 mm.", violation.message());
    }

    @Test
    void aisleWidthEqualToMinWidthIsValid() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.aisle(node, "aisle_2").put("width", 1200);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
    }

    // ------------------------------------------------------------------ product routes & orders

    @Test
    void detectsUnknownStationInRoute() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.product(node, "p_A").withArray("route").add("st_99");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, ROUTE_UNKNOWN_STATION);
        assertEquals(List.of("p_A", "st_99"), violation.entityIds());
        assertTrue(violation.message().contains("unknown station 'st_99'"));
        assertTrue(violation.message().contains("position 4"));
    }

    @Test
    void detectsRepeatedStationInRoute() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ArrayNode route = ScenarioTestFiles.product(node, "p_A").putArray("route");
        route.add("st_10").add("st_10").add("st_20").add("st_30").add("st_40");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, ROUTE_REPEATED_STATION);
        assertEquals(List.of("p_A", "st_10"), violation.entityIds());
        assertTrue(violation.message().contains("more than once"));
        assertTrue(violation.message().contains("positions 0, 1"));
    }

    @Test
    void detectsUnknownProductInOrder() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.order(node, "wo_001").put("productId", "p_MISSING");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, ORDER_UNKNOWN_PRODUCT);
        assertEquals(List.of("p_MISSING", "wo_001"), violation.entityIds());
        assertTrue(violation.message().contains("unknown product 'p_MISSING'"));
    }

    // ------------------------------------------------------------------ connections

    @Test
    void detectsUnknownTargetStationInConnection() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.withArray("connections").add(ScenarioTestFiles.json("""
                { "from": "st_10", "to": "st_99", "type": "conveyor", "travelTime": 1 }
                """));

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, CONNECTION_UNKNOWN_STATION);
        assertEquals(List.of("st_10", "st_99"), violation.entityIds());
        assertTrue(violation.message().contains("unknown target station 'st_99'"));
    }

    @Test
    void detectsUnknownSourceStationInConnection() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.withArray("connections").add(ScenarioTestFiles.json("""
                { "from": "st_99", "to": "st_10" }
                """));

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, CONNECTION_UNKNOWN_STATION);
        assertEquals(List.of("st_10", "st_99"), violation.entityIds());
        assertTrue(violation.message().contains("unknown source station 'st_99'"));
    }

    @Test
    void detectsUnreachableConsecutiveStations() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // Drop st_20 -> st_30 while keeping st_10 -> st_20 and st_30 -> st_40.
        node.withArray("connections").remove(1);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, CONNECTION_UNREACHABLE);
        assertEquals(List.of("p_A", "st_20", "st_30"), violation.entityIds());
        assertTrue(violation.message().contains("'st_20' to 'st_30'"));
    }

    @Test
    void detectsUnreachableWhenConnectionDirectionIsReversed() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode connection = (ObjectNode) node.withArray("connections").get(1);
        connection.put("from", "st_30");
        connection.put("to", "st_20");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, CONNECTION_UNREACHABLE);
        assertEquals(List.of("p_A", "st_20", "st_30"), violation.entityIds());
    }

    @Test
    void reachabilityUsesTransitiveConnections() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ArrayNode connections = node.putArray("connections");
        connections.add(ScenarioTestFiles.json("{ 'from': 'st_10', 'to': 'st_20' }".replace('\'', '"')));
        connections.add(ScenarioTestFiles.json("{ 'from': 'st_20', 'to': 'st_40' }".replace('\'', '"')));
        connections.add(ScenarioTestFiles.json("{ 'from': 'st_40', 'to': 'st_30' }".replace('\'', '"')));
        connections.add(ScenarioTestFiles.json("{ 'from': 'st_30', 'to': 'st_40' }".replace('\'', '"')));

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid via st_20 -> st_40 -> st_30 but got " + result.violations());
    }

    @Test
    void absentConnectionsMeanImplicitLinks() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.remove("connections");

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected implicit links to be valid but got " + result.violations());
    }

    @Test
    void explicitEmptyConnectionsMakeEveryRoutePairUnreachable() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.putArray("connections");

        ValidationResult result = validate(node);

        assertFalse(result.valid());
        assertEquals(List.of(CONNECTION_UNREACHABLE, CONNECTION_UNREACHABLE, CONNECTION_UNREACHABLE), codes(result));
        assertEquals(List.of("p_A", "st_10", "st_20"), result.violations().get(0).entityIds());
        assertEquals(List.of("p_A", "st_20", "st_30"), result.violations().get(1).entityIds());
        assertEquals(List.of("p_A", "st_30", "st_40"), result.violations().get(2).entityIds());
        assertEquals(new ValidationSummary(3, 0, 0), result.summary());
    }

    // ------------------------------------------------------------------ duplicate ids

    @Test
    void detectsDuplicateStationId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode duplicate = ScenarioTestFiles.station(node, "st_10").deepCopy();
        ScenarioTestFiles.setPos(duplicate, 50000, 0, 50000);
        ScenarioTestFiles.stations(node).add(duplicate);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, DUPLICATE_ID);
        assertEquals(List.of("st_10"), violation.entityIds());
        assertEquals("Duplicate station id 'st_10' is used 2 times.", violation.message());
    }

    @Test
    void detectsDuplicateZoneAndLineIds() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.withArray("zones").add(ScenarioTestFiles.json("""
                {
                  "id": "zone_1",
                  "name": "Duplicate zone",
                  "lines": [{
                    "id": "line_1",
                    "stations": [{
                      "id": "st_90",
                      "modelId": "eq.test@1.0.0",
                      "transform": { "pos": [50000, 0, 50000] },
                      "footprint": { "size": [1000, 1000] },
                      "process": { "cycleTime": { "dist": "constant", "value": 5 } }
                    }]
                  }]
                }
                """));

        ValidationResult result = validate(node);

        assertFalse(result.valid());
        assertEquals(List.of(DUPLICATE_ID, DUPLICATE_ID), codes(result));
        assertEquals(List.of("line_1"), result.violations().get(0).entityIds());
        assertEquals("Duplicate line id 'line_1' is used 2 times.", result.violations().get(0).message());
        assertEquals(List.of("zone_1"), result.violations().get(1).entityIds());
        assertEquals("Duplicate zone id 'zone_1' is used 2 times.", result.violations().get(1).message());
    }

    @Test
    void detectsDuplicateProductId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ScenarioTestFiles.product(node, "p_FLANGE").put("id", "p_SHAFT");

        ValidationResult result = validate(node);

        assertEquals(List.of(DUPLICATE_ID, ORDER_UNKNOWN_PRODUCT), codes(result));
        assertHasViolation(result, DUPLICATE_ID, List.of("p_SHAFT"));
        assertHasViolation(result, ORDER_UNKNOWN_PRODUCT, List.of("p_FLANGE", "wo_202"));
    }

    @Test
    void detectsDuplicateOrderId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.order(node, "wo_002").put("id", "wo_001");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, DUPLICATE_ID);
        assertEquals(List.of("wo_001"), violation.entityIds());
        assertEquals("Duplicate order id 'wo_001' is used 2 times.", violation.message());
    }

    @Test
    void detectsDuplicateShiftId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ScenarioTestFiles.shift(node, "shift_b").put("id", "shift_a");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, DUPLICATE_ID);
        assertEquals(List.of("shift_a"), violation.entityIds());
        assertEquals("Duplicate shift id 'shift_a' is used 2 times.", violation.message());
    }

    @Test
    void detectsDuplicateAisleId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ArrayNode aisles = node.withArray("aisles");
        aisles.add(aisles.get(0).deepCopy());

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, DUPLICATE_ID);
        assertEquals(List.of("aisle_1"), violation.entityIds());
        assertEquals("Duplicate aisle id 'aisle_1' is used 2 times.", violation.message());
    }

    // ------------------------------------------------------------------ shifts

    @Test
    void detectsShiftEndingAfterHorizon() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("end", 30000);
        shift.remove("breaks");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_WINDOW_INVALID);
        assertEquals(List.of("shift_day"), violation.entityIds());
        assertEquals("Shift shift_day ends at 30000 s, after the simulation horizon of 28800 s.",
                violation.message());
    }

    @ParameterizedTest
    @CsvSource({"28800, 28800", "15000, 14000"})
    void detectsShiftStartNotBeforeEnd(double start, double end) {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("start", start);
        shift.put("end", end);
        shift.remove("breaks");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_WINDOW_INVALID);
        assertEquals(List.of("shift_day"), violation.entityIds());
        assertTrue(violation.message().contains("start must be before end"));
    }

    @Test
    void detectsBreakOutsideShiftWindow() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode shiftBreak = (ObjectNode) ScenarioTestFiles.shift(node, "shift_day").withArray("breaks").get(0);
        shiftBreak.put("start", 14400);
        shiftBreak.put("end", 28801);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_BREAK_INVALID);
        assertEquals(List.of("shift_day"), violation.entityIds());
        assertEquals("Break 1 of shift shift_day [14400, 28801] s lies outside the shift window [0, 28800] s.",
                violation.message());
    }

    @Test
    void detectsBreakBeforeShiftStart() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ObjectNode shiftBreak = (ObjectNode) ScenarioTestFiles.shift(node, "shift_b").withArray("breaks").get(0);
        shiftBreak.put("start", 14000);
        shiftBreak.put("end", 14500);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_BREAK_INVALID);
        assertEquals(List.of("shift_b"), violation.entityIds());
        assertTrue(violation.message().contains("outside the shift window [15000, 28800] s"));
    }

    @Test
    void detectsBreakStartNotBeforeEnd() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ObjectNode shiftBreak = (ObjectNode) ScenarioTestFiles.shift(node, "shift_day").withArray("breaks").get(0);
        shiftBreak.put("start", 15000);
        shiftBreak.put("end", 15000);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_BREAK_INVALID);
        assertTrue(violation.message().contains("Break 1 of shift shift_day starts at 15000 s and ends at 15000 s"));
        assertTrue(violation.message().contains("start must be before end"));
    }

    @Test
    void breakAtShiftBoundariesIsValid() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // Breaks touching the shift start and the shift end are legal. Slivers keep the shift
        // calendar large enough for CAPACITY_INSUFFICIENT, which is checked separately.
        ArrayNode breaks = ScenarioTestFiles.shift(node, "shift_day").putArray("breaks");
        breaks.add(ScenarioTestFiles.json("{ \"start\": 0, \"end\": 60 }"));
        breaks.add(ScenarioTestFiles.json("{ \"start\": 28740, \"end\": 28800 }"));

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
    }

    // ------------------------------------------------------------------ capacity

    @Test
    void detectsCapacityInsufficient() {
        // Palletizing loads: st_10 = 120 * 6 = 720 s, st_20 = 120 * (14+16+22)/3 = 2080 s,
        // st_30 = 120 * (20+24+30)/3 = 2960 s, st_40 = 120 * 8 = 960 s.
        // A 2500 s horizon leaves 2500 s of shift time, so only st_30 is overloaded.
        ObjectNode node = ScenarioTestFiles.example("scenario-palletizing.json");
        ObjectNode simulation = (ObjectNode) node.get("simulation");
        simulation.put("horizon", 2500);
        simulation.put("warmup", 0);
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("end", 2500);
        shift.putArray("breaks");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, CAPACITY_INSUFFICIENT);
        assertEquals(List.of("st_30"), violation.entityIds());
        assertEquals("Station st_30 requires 2960 s of processing for routed orders but only 2500 s "
                + "of shift time are available within the 2500 s horizon.", violation.message());
        assertTrue(violation.fixHint().contains("st_30"));
    }

    @Test
    void capacityUsesShiftTimeMinusBreaksClippedToHorizon() {
        ObjectNode node = ScenarioTestFiles.example("scenario-palletizing.json");
        ObjectNode simulation = (ObjectNode) node.get("simulation");
        simulation.put("horizon", 2500);
        simulation.put("warmup", 0);
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("end", 2500);
        shift.putArray("breaks").add(ScenarioTestFiles.json("{ \"start\": 0, \"end\": 100 }"));

        // available = 2500 - 100 = 2400 s < 2960 s load of st_30 (st_20 needs 2080 s <= 2400 s)
        ValidationResult result = validate(node);
        Violation violation = onlyViolation(result, CAPACITY_INSUFFICIENT);
        assertEquals(List.of("st_30"), violation.entityIds());
        assertTrue(violation.message().contains("only 2400 s of shift time"), violation.message());

        // 50 units: st_20 load = 866.67 s <= 1000 s, st_30 load = 1233.33 s > 1000 s available
        ObjectNode small = ScenarioTestFiles.example("scenario-palletizing.json");
        ((ObjectNode) small.get("simulation")).put("horizon", 1000);
        ((ObjectNode) small.get("simulation")).put("warmup", 0);
        ObjectNode smallShift = ScenarioTestFiles.shift(small, "shift_day");
        smallShift.put("end", 1000);
        smallShift.putArray("breaks");
        ArrayNode orders = small.putArray("orders");
        orders.add(ScenarioTestFiles.json("{ 'id': 'wo_101', 'productId': 'p_CARTON', 'qty': 50, 'releaseAt': 0 }"
                .replace('\'', '"')));

        ValidationResult single = validate(small);
        Violation st30 = onlyViolation(single, CAPACITY_INSUFFICIENT);
        assertEquals(List.of("st_30"), st30.entityIds());
        assertTrue(st30.message().contains("1233.33 s"), st30.message());
    }

    @Test
    void capacityLoadsLognormalMeanCorrectly() {
        // Machining st_10: lognormal(mu=4.1, sigma=0.15) mean = exp(4.1 + 0.15^2 / 2)
        // = exp(4.11125) = 61.0229...; 300 units -> 18306.88 s.
        // Keep only shift_a (0..14400) so 14400 s are available.
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ArrayNode shifts = node.putArray("shifts");
        shifts.add(ScenarioTestFiles.json("{ 'id': 'shift_a', 'start': 0, 'end': 14400 }".replace('\'', '"')));
        // available 14400 < 18306.88 (st_10) and < 20000 (st_20, triangular mean 200/3 * 300)
        ValidationResult result = validate(node);
        List<Violation> capacity = result.violations().stream()
                .filter(v -> v.code().equals(CAPACITY_INSUFFICIENT)).toList();
        assertEquals(2, capacity.size(), () -> "violations: " + result.violations());
        assertEquals(List.of("st_10"), capacity.get(0).entityIds());
        assertEquals("Station st_10 requires 18306.88 s of processing for routed orders but only 14400 s "
                + "of shift time are available within the 28800 s horizon.", capacity.get(0).message());
        assertEquals(List.of("st_20"), capacity.get(1).entityIds());
        assertTrue(capacity.get(1).message().contains("20000 s"), capacity.get(1).message());
    }

    @Test
    void capacityIsSkippedWhenShiftCalendarIsStructurallyInvalid() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.shift(node, "shift_day").put("end", 28800);
        ScenarioTestFiles.shift(node, "shift_day").put("start", 28800);
        ScenarioTestFiles.shift(node, "shift_day").putArray("breaks");

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_WINDOW_INVALID);
        assertEquals(List.of("shift_day"), violation.entityIds());
    }

    // ------------------------------------------------------------------ BOM, due dates, product coverage

    @Test
    void warnsWhenProductBomIsMissingOrEmpty() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.product(node, "p_A").remove("bom");

        ValidationResult result = validate(node);

        assertTrue(result.valid(), "missing BOM is only a warning");
        assertEquals(1, result.violations().size());
        Violation violation = result.violations().get(0);
        assertEquals(PRODUCT_BOM_MISSING, violation.code());
        assertEquals(Severity.warning, violation.severity());
        assertEquals(List.of("p_A"), violation.entityIds());
        assertTrue(violation.message().contains("p_A"));
        assertNotNull(violation.fixHint());
        assertEquals(new ValidationSummary(0, 1, 0), result.summary());

        // explicit empty bom triggers the same warning
        ScenarioTestFiles.product(node, "p_A").putArray("bom");
        ValidationResult empty = validate(node);
        assertEquals(PRODUCT_BOM_MISSING, empty.violations().get(0).code());
        assertEquals(Severity.warning, empty.violations().get(0).severity());
    }

    @Test
    void warnsWhenOrderDueDateIsUnreachable() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        // p_A cycle mean sum = 8 + (5+6+9)/3 + (4+5+7)/3 + 12 = 32 s/unit.
        // wo_001: releaseAt 0 + 120 * 32 = 3840 s > dueAt 3000 s.
        // wo_002: releaseAt 12000 + 80 * 32 = 14560 s <= dueAt 28800 s.
        ScenarioTestFiles.order(node, "wo_001").put("dueAt", 3000);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), "unreachable due date is only a warning");
        assertEquals(1, result.violations().size());
        Violation violation = result.violations().get(0);
        assertEquals(ORDER_DUE_DATE_UNREACHABLE, violation.code());
        assertEquals(Severity.warning, violation.severity());
        assertEquals(List.of("wo_001"), violation.entityIds());
        assertEquals("Order wo_001 earliest estimated completion is 3840 s (releaseAt 0 s + 120 x 32 s) "
                + "which exceeds dueAt 3000 s.", violation.message());
        assertNotNull(violation.fixHint());
        assertEquals(new ValidationSummary(0, 1, 0), result.summary());
    }

    @Test
    void dueDateEqualToEstimatedCompletionIsReachable() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.order(node, "wo_001").put("dueAt", 3840);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid but got " + result.violations());
        assertTrue(result.violations().isEmpty());
    }

    @Test
    void dueDateWarningOnlyForOrdersWithAnUnreachableDueAt() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.order(node, "wo_001").remove("dueAt");
        ScenarioTestFiles.order(node, "wo_002").put("dueAt", 1);

        ValidationResult result = validate(node);

        assertTrue(result.valid());
        assertEquals(1, result.violations().size());
        Violation violation = result.violations().get(0);
        assertEquals(ORDER_DUE_DATE_UNREACHABLE, violation.code());
        assertEquals(Severity.warning, violation.severity());
        assertEquals(List.of("wo_002"), violation.entityIds());
        assertEquals("Order wo_002 earliest estimated completion is 14560 s (releaseAt 12000 s + 80 x 32 s) "
                + "which exceeds dueAt 1 s.", violation.message());
        assertEquals(new ValidationSummary(0, 1, 0), result.summary());
    }

    @Test
    void reportsProductWithoutOrdersAsInfo() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        // drop all orders of p_FLANGE -> wo_202 removed
        ArrayNode orders = node.withArray("orders");
        for (int i = orders.size() - 1; i >= 0; i--) {
            if ("wo_202".equals(orders.get(i).path("id").asText())) {
                orders.remove(i);
            }
        }

        ValidationResult result = validate(node);

        assertTrue(result.valid(), "unused product is only an info");
        assertEquals(1, result.violations().size());
        Violation violation = result.violations().get(0);
        assertEquals(PRODUCT_WITHOUT_ORDERS, violation.code());
        assertEquals(Severity.info, violation.severity());
        assertEquals(List.of("p_FLANGE"), violation.entityIds());
        assertTrue(violation.message().contains("p_FLANGE"));
        assertNotNull(violation.fixHint());
        assertEquals(new ValidationSummary(0, 0, 1), result.summary());
    }

    @Test
    void newRulesCombineWithExistingRulesAndKeepCanonicalOrdering() {
        ObjectNode node = ScenarioTestFiles.example("scenario-palletizing.json");
        // capacity error (st_30) + due date warning (wo_101) + bom warning (p_CARTON) + unused product (p_B)
        ObjectNode simulation = (ObjectNode) node.get("simulation");
        simulation.put("horizon", 2500);
        simulation.put("warmup", 0);
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("end", 2500);
        shift.putArray("breaks");
        ScenarioTestFiles.order(node, "wo_101").put("dueAt", 10);
        ScenarioTestFiles.product(node, "p_CARTON").remove("bom");
        node.withArray("products").add(ScenarioTestFiles.json(
                "{ \"id\": \"p_B\", \"route\": [\"st_10\"], \"bom\": [\"mat_1\"] }"));

        ValidationResult result = validate(node);

        assertFalse(result.valid());
        assertEquals(List.of(
                CAPACITY_INSUFFICIENT,
                ORDER_DUE_DATE_UNREACHABLE,
                PRODUCT_BOM_MISSING,
                PRODUCT_WITHOUT_ORDERS), codes(result));
        assertEquals(new ValidationSummary(1, 2, 1), result.summary());
        assertEquals(List.of("st_30"), result.violations().get(0).entityIds());
        assertEquals(List.of("wo_101"), result.violations().get(1).entityIds());
        assertEquals(List.of("p_CARTON"), result.violations().get(2).entityIds());
        assertEquals(List.of("p_B"), result.violations().get(3).entityIds());
    }

    @Test
    void detectsOverlappingShifts() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ScenarioTestFiles.shift(node, "shift_b").put("start", 14000);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, SHIFT_OVERLAP);
        assertEquals(List.of("shift_a", "shift_b"), violation.entityIds());
        assertEquals("Shifts shift_a [0, 14400] s and shift_b [14000, 28800] s overlap.", violation.message());
    }

    @Test
    void adjacentShiftsDoNotOverlap() {
        ObjectNode node = ScenarioTestFiles.example("scenario-machining.json");
        ScenarioTestFiles.shift(node, "shift_b").put("start", 14400);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected adjacent shifts to be valid but got " + result.violations());
    }

    // ------------------------------------------------------------------ distributions

    static Stream<Arguments> invalidDistributions() {
        return Stream.of(
                Arguments.of("{'dist':'triangular','min':5,'mode':12,'max':9}",
                        "triangular requires min <= mode <= max (min=5, mode=12, max=9)"),
                Arguments.of("{'dist':'triangular','min':10,'mode':5,'max':9}",
                        "triangular requires min <= mode <= max (min=10, mode=5, max=9)"),
                Arguments.of("{'dist':'uniform','min':10,'max':5}",
                        "uniform requires min <= max (min=10, max=5)"),
                Arguments.of("{'dist':'normal','mean':5,'stdDev':1,'min':10,'max':8}",
                        "normal truncation bounds require min <= max (min=10, max=8)"),
                Arguments.of("{'dist':'empirical','samples':[]}",
                        "empirical distribution requires at least one sample"));
    }

    @ParameterizedTest
    @MethodSource("invalidDistributions")
    void detectsInvalidDistribution(String distributionJson, String expectedProblem) {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(node, "st_10"), distributionJson);

        ValidationResult result = validate(node);

        Violation violation = onlyViolation(result, DISTRIBUTION_INVALID);
        assertEquals(List.of("st_10"), violation.entityIds());
        assertEquals("Station st_10 process.cycleTime is invalid: " + expectedProblem + ".",
                violation.message());
    }

    @ParameterizedTest
    @MethodSource("validDistributions")
    void acceptsValidDistributions(String distributionJson) {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(node, "st_10"), distributionJson);

        ValidationResult result = validate(node);

        assertTrue(result.valid(), () -> "expected valid for " + distributionJson + " but got " + result.violations());
    }

    static Stream<String> validDistributions() {
        return Stream.of(
                "{'dist':'constant','value':0}",
                "{'dist':'uniform','min':5,'max':5}",
                "{'dist':'uniform','min':2,'max':9}",
                "{'dist':'triangular','min':5,'mode':5,'max':5}",
                "{'dist':'triangular','min':4,'mode':5,'max':7}",
                "{'dist':'normal','mean':5,'stdDev':1}",
                "{'dist':'normal','mean':5,'stdDev':1,'min':10}",
                "{'dist':'normal','mean':5,'stdDev':1,'min':2,'max':10}",
                "{'dist':'lognormal','mu':4.1,'sigma':0.15}",
                "{'dist':'exponential','mean':3}",
                "{'dist':'empirical','samples':[3,4,5]}");
    }

    @Test
    void distributionViolationsAreOrderedByEntityId() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(node, "st_10"), "{'dist':'empirical','samples':[]}");
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(node, "st_20"), "{'dist':'uniform','min':10,'max':5}");

        ValidationResult result = validate(node);

        assertFalse(result.valid());
        assertEquals(List.of(DISTRIBUTION_INVALID, DISTRIBUTION_INVALID), codes(result));
        assertEquals(List.of("st_10"), result.violations().get(0).entityIds());
        assertEquals(List.of("st_20"), result.violations().get(1).entityIds());
        assertEquals(new ValidationSummary(2, 0, 0), result.summary());
    }

    // ------------------------------------------------------------------ determinism

    @Test
    void violationsAreSortedAndIndependentOfInputOrder() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ((ObjectNode) node.withArray("aisles").get(0)).put("width", 1000);
        ((ObjectNode) node.withArray("aisles").get(1)).put("width", 1000);
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(node, "st_40"), 10500, 0, 5000);
        ScenarioTestFiles.order(node, "wo_002").put("productId", "p_UNKNOWN");
        ObjectNode shift = ScenarioTestFiles.shift(node, "shift_day");
        shift.put("end", 30000);
        shift.remove("breaks");

        ValidationResult first = validate(node);

        assertEquals("1.0", first.schemaVersion());
        assertEquals("scn_inspection_line", first.scenarioId());
        assertFalse(first.valid());
        assertEquals(List.of(
                AISLE_WIDTH_BELOW_MIN,
                AISLE_WIDTH_BELOW_MIN,
                LAYOUT_CLEARANCE_VIOLATION,
                ORDER_UNKNOWN_PRODUCT,
                SHIFT_WINDOW_INVALID), codes(first));
        assertEquals(List.of("aisle_1"), first.violations().get(0).entityIds());
        assertEquals(List.of("aisle_2"), first.violations().get(1).entityIds());
        assertEquals(List.of("st_30", "st_40"), first.violations().get(2).entityIds());
        assertEquals(List.of("p_UNKNOWN", "wo_002"), first.violations().get(3).entityIds());
        assertEquals(List.of("shift_day"), first.violations().get(4).entityIds());
        assertEquals(new ValidationSummary(5, 0, 0), first.summary());

        // Same input, second run -> identical result.
        assertEquals(first, validate(node));
        Scenario scenario = ScenarioTestFiles.toScenario(node);
        assertEquals(validator.validate(scenario), validator.validate(scenario));

        // Reordering aisles and orders in the document must not change the canonical result.
        ObjectNode reordered = node.deepCopy();
        ArrayNode aisles = reordered.withArray("aisles");
        JsonNode firstAisle = aisles.get(0).deepCopy();
        aisles.set(0, aisles.get(1).deepCopy());
        aisles.set(1, firstAisle);
        ArrayNode orders = reordered.withArray("orders");
        JsonNode firstOrder = orders.get(0).deepCopy();
        orders.set(0, orders.get(1).deepCopy());
        orders.set(1, firstOrder);
        assertEquals(first, validate(reordered));

        // Every violation has sorted, unique entityIds and is ordered by (code, entityIds, message).
        List<Violation> violations = new ArrayList<>(first.violations());
        for (Violation violation : violations) {
            List<String> ids = violation.entityIds();
            assertEquals(ids.stream().distinct().sorted().toList(), ids, "entityIds must be sorted and unique");
        }
    }
}
