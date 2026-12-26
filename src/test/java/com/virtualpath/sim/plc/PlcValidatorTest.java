package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.PlcTestExamples;
import com.virtualpath.sim.support.ScenarioTestFiles;

class PlcValidatorTest {

    private static final String VALID = """
            {
              'schemaVersion': '1.0', 'name': 'valid', 'durationMs': 500, 'scanCycleMs': 10,
              'program': { 'id': 'p', 'rungs': [
                { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                  'output': { 'kind': 'COIL', 'address': 'Q0.0' } },
                { 'id': 'r2', 'conditions': [ { 'address': 'DB1.DBW0', 'op': '>=', 'value': 2 } ],
                  'parallel': [ [ { 'address': 'I0.1' } ], [ { 'address': 'M0.0', 'normallyClosed': true } ] ],
                  'output': { 'kind': 'TON', 'name': 'T1', 'presetMs': 50, 'address': 'Q0.1' } },
                { 'id': 'r3', 'conditions': [ { 'address': 'I0.2' } ],
                  'output': { 'kind': 'CTU', 'name': 'C1', 'preset': 3, 'address': 'Q0.2', 'resetAddress': 'I0.3' } }
              ] },
              'events': [
                { 'atMs': 10, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 20 },
                { 'atMs': 20, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 1 },
                { 'atMs': 30, 'kind': 'SET_BIT', 'address': 'M10.0' },
                { 'atMs': 40, 'kind': 'CLEAR_BIT', 'address': 'DB3.DBX0.1' }
              ]
            }
            """;

    private static PlcScenario toScenario(String singleQuoted) {
        ObjectNode node = ScenarioTestFiles.json(singleQuoted.replace('\'', '"'));
        return PlcTestExamples.toScenario(node);
    }

    private static ObjectNode base() {
        return ScenarioTestFiles.json(VALID.replace('\'', '"'));
    }

    private static List<String> errors(String singleQuoted) {
        return PlcValidator.validate(toScenario(singleQuoted));
    }

    private static void assertHasError(List<String> errors, String fragment) {
        assertFalse(errors.isEmpty(), "expected validation errors containing: " + fragment);
        assertTrue(errors.stream().anyMatch(error -> error.contains(fragment)),
                "expected an error containing '" + fragment + "' but got " + errors);
    }

    @Test
    void acceptsValidScenarioAndAllBundledExamples() {
        assertEquals(List.of(), PlcValidator.validate(PlcTestExamples.toScenario(base())));
        for (String id : PlcTestExamples.IDS) {
            assertEquals(List.of(), PlcValidator.validate(PlcTestExamples.scenario(id)), id);
        }
    }

    @Test
    void rejectsNullScenario() {
        List<String> errors = PlcValidator.validate(null);
        assertEquals(List.of("scenario: request body must not be null."), errors);
    }

    @Test
    void rejectsInvalidEnvelopeFields() {
        ObjectNode schema = base();
        schema.put("schemaVersion", "2.0");
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(schema)), "schemaVersion: must be \"1.0\"");

        ObjectNode name = base();
        name.put("name", "  ");
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(name)), "name: must not be blank");

        ObjectNode longName = base();
        longName.put("name", "x".repeat(201));
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(longName)), "name: must be at most 200");

        ObjectNode longDescription = base();
        longDescription.put("description", "x".repeat(2001));
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(longDescription)),
                "description: must be at most 2000");

        ObjectNode noDuration = base();
        noDuration.remove("durationMs");
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(noDuration)), "durationMs: must not be null");

        ObjectNode zeroDuration = base();
        zeroDuration.put("durationMs", 0);
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(zeroDuration)), "durationMs: must be in 1..3600000");

        ObjectNode scanZero = base();
        scanZero.put("scanCycleMs", 0);
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(scanZero)), "scanCycleMs: must be in 1..60000");

        ObjectNode scanTooLong = base();
        scanTooLong.put("scanCycleMs", 60001);
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(scanTooLong)),
                "scanCycleMs: must be in 1..60000");

        ObjectNode tooManyScans = base();
        tooManyScans.put("durationMs", 3_600_000);
        tooManyScans.put("scanCycleMs", 1);
        assertHasError(PlcValidator.validate(PlcTestExamples.toScenario(tooManyScans)), "produces 3600001 scans");
    }

    @Test
    void rejectsInvalidProgramAndRungStructure() {
        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100 }
                """), "program: must not be null.");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [] } }
                """), "program.rungs: must contain at least one rung.");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'bad id', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }
                """), "program.id");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } },
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.1' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.1' } } ] } }
                """), "duplicate rung id 'r1'");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }
                """), "program.rungs[0].conditions: must contain at least one condition.");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ], 'parallel': [ [] ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }
                """), "program.rungs[0].parallel[0]: must contain at least one condition.");
    }

    @Test
    void rejectsInvalidConditions() {
        assertHasError(errors(singleCoilRung("{ 'address': 'Q0.9' }")),
                "program.rungs[0].conditions[0].address: Invalid PLC address 'Q0.9'");

        assertHasError(errors(singleCoilRung("{ 'address': 'I0.0', 'op': '==', 'value': 1 }")),
                "program.rungs[0].conditions[0].op: only valid for numeric data block addresses");

        assertHasError(errors(singleCoilRung("{ 'address': 'I0.0', 'value': 1 }")),
                "program.rungs[0].conditions[0].value: only valid for numeric data block addresses");

        List<String> numericMissing = errors(singleCoilRung("{ 'address': 'DB1.DBW0' }"));
        assertHasError(numericMissing, "program.rungs[0].conditions[0].op: required for numeric addresses");
        assertHasError(numericMissing, "program.rungs[0].conditions[0].value: required for numeric addresses");

        assertHasError(errors(singleCoilRung("{ 'address': 'DB1.DBW0', 'op': '~=', 'value': 1 }")),
                "must be one of ==, !=, <, <=, >, >=");

        assertHasError(errors(singleCoilRung("{ 'address': 'DB1.DBB0', 'op': '==', 'value': 256 }")),
                "value: must be in 0..255 for DB1.DBB0");

        assertHasError(errors(singleCoilRung("{ 'address': 'DB1.DBW0', 'op': '==', 'value': 65536 }")),
                "value: must be in 0..65535 for DB1.DBW0");

        assertHasError(errors(singleCoilRung("{ 'address': 'DB1.DBD0', 'op': '==', 'value': 4294967296 }")),
                "value: must be in 0..4294967295 for DB1.DBD0");

        assertHasError(errors(singleCoilRung("{ 'address': 'DB1.DBW0', 'op': '<', 'value': -1 }")),
                "value: must be in 0..65535 for DB1.DBW0");

        assertHasError(errors("""
                { 'schemaVersion': '1.0', 'name': 't', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' }, null ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }
                """), "program.rungs[0].conditions[1]: condition must not be null.");
    }

    private static String singleCoilRung(String condition) {
        return "{ 'schemaVersion': '1.0', 'name': 't', 'durationMs': 500, 'program': { 'id': 'p', 'rungs': [ "
                + "{ 'id': 'r1', 'conditions': [ " + condition + " ], "
                + "'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }";
    }

    private static String singleOutput(String output) {
        return "{ 'schemaVersion': '1.0', 'name': 't', 'durationMs': 500, 'program': { 'id': 'p', 'rungs': [ "
                + "{ 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ], 'output': " + output + " } ] } }";
    }

    @Test
    void rejectsInvalidOutputs() {
        assertHasError(errors(singleOutput("{ 'kind': 'LATCH', 'address': 'Q0.0' }")),
                "kind: must be one of COIL, SET, RESET, TON, TOF, CTU");

        assertHasError(errors(singleOutput("{ 'kind': 'COIL', 'address': 'I0.0' }")),
                "inputs (In.b) are read-only");

        assertHasError(errors(singleOutput("{ 'kind': 'COIL', 'address': 'DB1.DBW0' }")),
                "output must be a writable bit");

        assertHasError(errors(singleOutput("{ 'kind': 'COIL', 'address': 'Q0.0', 'name': 'T1' }")),
                "name: not allowed for COIL");

        assertHasError(errors(singleOutput("{ 'kind': 'SET', 'address': 'M0.0', 'preset': 1 }")),
                "preset: not allowed for SET");

        assertHasError(errors(singleOutput("{ 'kind': 'RESET', 'address': 'Q0.0', 'resetAddress': 'I0.0' }")),
                "resetAddress: not allowed for RESET");

        assertHasError(errors(singleOutput("{ 'kind': 'TON', 'presetMs': 10, 'address': 'Q0.0' }")),
                "name: must not be blank");

        assertHasError(errors(singleOutput("{ 'kind': 'TON', 'name': 'T1', 'address': 'Q0.0' }")),
                "presetMs: required for TON");

        assertHasError(errors(singleOutput("{ 'kind': 'TOF', 'name': 'T1', 'presetMs': -1, 'address': 'Q0.0' }")),
                "presetMs: must be in 0..3600000");

        assertHasError(errors(singleOutput("{ 'kind': 'TON', 'name': 'T1', 'presetMs': 10, 'preset': 2, 'address': 'Q0.0' }")),
                "preset: not allowed for TON");

        assertHasError(errors(singleOutput("{ 'kind': 'TOF', 'name': 'T1', 'presetMs': 10, 'resetAddress': 'I0.0', 'address': 'Q0.0' }")),
                "resetAddress: not allowed for TOF");

        assertHasError(errors(singleOutput("{ 'kind': 'CTU', 'name': 'C1', 'address': 'Q0.0' }")),
                "preset: required for CTU");

        assertHasError(errors(singleOutput("{ 'kind': 'CTU', 'name': 'C1', 'preset': 0, 'address': 'Q0.0' }")),
                "preset: must be in 1..1000000");

        assertHasError(errors(singleOutput("{ 'kind': 'CTU', 'name': 'C1', 'preset': 3, 'presetMs': 10, 'address': 'Q0.0' }")),
                "presetMs: not allowed for CTU");

        assertHasError(errors(singleOutput("{ 'kind': 'CTU', 'name': 'C1', 'preset': 3, 'resetAddress': 'DB1.DBW0', 'address': 'Q0.0' }")),
                "resetAddress: must be a bit address");

        assertHasError(errors("{ 'schemaVersion': '1.0', 'name': 't', 'durationMs': 500, 'program': { 'id': 'p', 'rungs': [ "
                + "{ 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ], 'output': { 'kind': 'TON', 'name': 'T1', 'presetMs': 10, 'address': 'Q0.0' } }, "
                + "{ 'id': 'r2', 'conditions': [ { 'address': 'I0.1' } ], 'output': { 'kind': 'TOF', 'name': 'T1', 'presetMs': 10, 'address': 'Q0.1' } } ] } }"),
                "duplicate timer name 'T1'");

        assertHasError(errors("{ 'schemaVersion': '1.0', 'name': 't', 'durationMs': 500, 'program': { 'id': 'p', 'rungs': [ "
                + "{ 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ], 'output': { 'kind': 'CTU', 'name': 'C1', 'preset': 2, 'address': 'Q0.0' } }, "
                + "{ 'id': 'r2', 'conditions': [ { 'address': 'I0.1' } ], 'output': { 'kind': 'CTU', 'name': 'C1', 'preset': 2, 'address': 'Q0.1' } } ] } }"),
                "duplicate counter name 'C1'");
    }

    private static String scenarioWithEvent(String eventJson) {
        return "{ 'schemaVersion': '1.0', 'name': 't', 'durationMs': 500, 'scanCycleMs': 10, 'program': { 'id': 'p', 'rungs': [ "
                + "{ 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ], 'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] }, "
                + "'events': [ " + eventJson + " ] }";
    }

    @Test
    void rejectsInvalidEvents() {
        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'TOGGLE_BIT', 'address': 'I0.0' }")),
                "events[0].kind: must be one of SET_BIT, CLEAR_BIT, PULSE_BIT, WRITE_VALUE");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': -1, 'kind': 'SET_BIT', 'address': 'I0.0' }")),
                "events[0].atMs: must be in 0..500");

        assertHasError(errors(scenarioWithEvent("{ 'kind': 'SET_BIT', 'address': 'I0.0' }")),
                "events[0].atMs: must not be null");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 501, 'kind': 'SET_BIT', 'address': 'I0.0' }")),
                "events[0].atMs: must be in 0..500");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'SET_BIT', 'address': 'Q0.0' }")),
                "Q outputs are driven by the program");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'SET_BIT', 'address': 'I0.0', 'value': 1 }")),
                "value: not allowed for SET_BIT");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'CLEAR_BIT', 'address': 'I0.0', 'durationMs': 5 }")),
                "durationMs: not allowed for CLEAR_BIT");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'PULSE_BIT', 'address': 'I0.0' }")),
                "durationMs: required for PULSE_BIT");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 0 }")),
                "durationMs: must be in 1..3600000");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 490, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 20 }")),
                "PULSE_BIT ends at 510ms which exceeds durationMs 500");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'I0.0', 'value': 1 }")),
                "WRITE_VALUE requires a numeric DB address");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0' }")),
                "value: required for WRITE_VALUE");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 65536 }")),
                "value: must be in 0..65535 for DB1.DBW0");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBB0', 'value': 256 }")),
                "value: must be in 0..255 for DB1.DBB0");

        assertHasError(errors(scenarioWithEvent("{ 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 1, 'durationMs': 5 }")),
                "durationMs: not allowed for WRITE_VALUE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{ 'atMs': 10, 'kind': 'SET_BIT', 'address': 'M0.0' }",
            "{ 'atMs': 10, 'kind': 'CLEAR_BIT', 'address': 'DB2.DBX0.7' }",
            "{ 'atMs': 490, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 10 }",
            "{ 'atMs': 0, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBB0', 'value': 255 }",
            "{ 'atMs': 0, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 65535 }",
            "{ 'atMs': 0, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBD0', 'value': 4294967295 }",
            "{ 'atMs': 500, 'kind': 'SET_BIT', 'address': 'I0.0' }"
    })
    void acceptsValidEventBoundaries(String eventJson) {
        assertEquals(List.of(), errors(scenarioWithEvent(eventJson)));
    }

    @Test
    void requireValidThrowsPlcScenarioExceptionWithEveryDetail() {
        PlcScenario scenario = toScenario("""
                { 'schemaVersion': '1.0', 'name': '', 'durationMs': 0,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] } }
                """);
        PlcScenarioException ex = assertThrows(PlcScenarioException.class, () -> PlcValidator.requireValid(scenario));
        assertEquals("PLC scenario validation failed.", ex.getMessage());
        assertEquals(2, ex.details().size());
    }

    private static List<String> plantErrors(ObjectNode node) {
        return PlcValidator.validate(PlcTestExamples.toScenario(node));
    }

    @Test
    void rejectsInvalidPlantEnvelopeAndDevices() {
        ObjectNode empty = PlcTestExamples.node("closed-loop-cylinder-sort");
        empty.with("plant").putArray("devices");
        assertHasError(plantErrors(empty), "plant.devices: must contain at least one device.");

        ObjectNode seed = PlcTestExamples.node("closed-loop-cylinder-sort");
        seed.with("plant").put("seed", -1);
        assertHasError(plantErrors(seed), "plant.seed: must be in 0..2147483647.");

        ObjectNode badKind = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) badKind.at("/plant/devices/0")).put("kind", "ROBOT");
        assertHasError(plantErrors(badKind), "plant.devices[0].kind: must be one of CYLINDER, VISION_STATION, CONVEYOR.");

        ObjectNode duplicateId = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) duplicateId.at("/plant/devices/1")).put("id", "cyl1");
        assertHasError(plantErrors(duplicateId), "duplicate device id 'cyl1'.");

        ObjectNode cylinderWithVisionField = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) cylinderWithVisionField.at("/plant/devices/0")).put("triggerOutput", "Q0.9");
        assertHasError(plantErrors(cylinderWithVisionField),
                "plant.devices[0].triggerOutput: not allowed for CYLINDER.");

        ObjectNode visionWithCylinderField = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) visionWithCylinderField.at("/plant/devices/1")).put("strokeMs", 100);
        assertHasError(plantErrors(visionWithCylinderField),
                "plant.devices[1].strokeMs: not allowed for VISION_STATION.");
    }

    @Test
    void rejectsInvalidCylinderAndVisionDevices() {
        ObjectNode missingStroke = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) missingStroke.at("/plant/devices/0")).remove("strokeMs");
        assertHasError(plantErrors(missingStroke), "plant.devices[0].strokeMs: must not be null.");

        ObjectNode zeroStroke = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) zeroStroke.at("/plant/devices/0")).put("strokeMs", 0);
        assertHasError(plantErrors(zeroStroke), "plant.devices[0].strokeMs: must be in 1..3600000.");

        ObjectNode bigJitter = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) bigJitter.at("/plant/devices/0")).put("strokeJitterMs", 60001);
        assertHasError(plantErrors(bigJitter), "plant.devices[0].strokeJitterMs: must be in 0..60000.");

        ObjectNode badPosition = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) badPosition.at("/plant/devices/0")).put("initialPosition", "UP");
        assertHasError(plantErrors(badPosition),
                "plant.devices[0].initialPosition: must be RETRACTED or EXTENDED.");

        ObjectNode readFromInput = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) readFromInput.at("/plant/devices/0")).put("extendOutput", "I0.0");
        assertHasError(plantErrors(readFromInput),
                "plant.devices[0].extendOutput: must be a bit address in Q, M or DB (In.b is driven by the plant).");

        ObjectNode writeToOutput = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) writeToOutput.at("/plant/devices/0")).put("extendedInput", "Q0.0");
        assertHasError(plantErrors(writeToOutput),
                "plant.devices[0].extendedInput: must be a bit address in I, M or DB (Qn.b is driven by the program).");

        ObjectNode sameValves = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) sameValves.at("/plant/devices/0")).put("retractOutput", "Q0.1");
        assertHasError(plantErrors(sameValves), "plant.devices[0].retractOutput: must differ from extendOutput.");

        ObjectNode sameSensors = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) sameSensors.at("/plant/devices/0")).put("retractedInput", "I0.2");
        assertHasError(plantErrors(sameSensors), "plant.devices[0].retractedInput: must differ from extendedInput.");

        ObjectNode sameResults = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) sameResults.at("/plant/devices/1")).put("ngBit", "M20.1");
        assertHasError(plantErrors(sameResults), "plant.devices[1].ngBit: must differ from passBit.");

        ObjectNode sharedBit = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) sharedBit.at("/plant/devices/1")).put("passBit", "I0.1");
        assertHasError(plantErrors(sharedBit),
                "plant.devices[1].passBit: bit I0.1 is already written by plant.devices[0].retractedInput.");

        ObjectNode badProbability = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) badProbability.at("/plant/devices/1")).put("passProbability", 1.5);
        assertHasError(plantErrors(badProbability), "plant.devices[1].passProbability: must be in 0..1.");

        ObjectNode negativeInspection = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) negativeInspection.at("/plant/devices/1")).put("inspectionMs", -1);
        assertHasError(plantErrors(negativeInspection), "plant.devices[1].inspectionMs: must be in 0..3600000.");

        ObjectNode bigInspectionJitter = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) bigInspectionJitter.at("/plant/devices/1")).put("inspectionJitterMs", 60001);
        assertHasError(plantErrors(bigInspectionJitter),
                "plant.devices[1].inspectionJitterMs: must be in 0..60000.");

        ObjectNode triggerFromInput = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) triggerFromInput.at("/plant/devices/1")).put("triggerOutput", "I0.0");
        assertHasError(plantErrors(triggerFromInput),
                "plant.devices[1].triggerOutput: must be a bit address in Q, M or DB (In.b is driven by the plant).");
    }

    private static ObjectNode conveyorScenario(String deviceJson) {
        String quoted = """
                { 'schemaVersion': '1.0', 'name': 'conv', 'durationMs': 500, 'scanCycleMs': 10,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'plant': { 'devices': [ %s ] } }
                """.formatted(deviceJson).replace('\'', '"');
        return ScenarioTestFiles.json(quoted);
    }

    @Test
    void validatesConveyorDeviceFields() {
        assertEquals(List.of(), plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                  'spacingMs': 200, 'presentMs': 40, 'offsetMs': 0 }
                """)));

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                  'spacingMs': 200, 'presentMs': 201 }
                """)), "plant.devices[0].presentMs: must be <= spacingMs (200).");

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                  'spacingMs': 200, 'presentMs': 40, 'offsetMs': 200 }
                """)), "plant.devices[0].offsetMs: must be < spacingMs (200).");

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                  'presentMs': 40 }
                """)), "plant.devices[0].spacingMs: must not be null.");

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'I0.0', 'partSensor': 'I0.1',
                  'spacingMs': 200, 'presentMs': 40 }
                """)), "plant.devices[0].runOutput: must be a bit address in Q, M or DB (In.b is driven by the plant).");

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'Q0.1',
                  'spacingMs': 200, 'presentMs': 40 }
                """)), "plant.devices[0].partSensor: must be a bit address in I, M or DB (Qn.b is driven by the program).");

        assertHasError(plantErrors(conveyorScenario("""
                { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                  'spacingMs': 200, 'presentMs': 40, 'inspectionMs': 10 }
                """)), "plant.devices[0].inspectionMs: not allowed for CONVEYOR.");
    }
}
