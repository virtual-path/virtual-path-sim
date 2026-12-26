package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.PlcTestExamples;
import com.virtualpath.sim.support.ScenarioTestFiles;

class PlcPlantTest {

    private final PlcRunner runner = new PlcRunner();

    private static PlcScenario json(String singleQuotedJson) {
        ObjectNode node = ScenarioTestFiles.json(singleQuotedJson.replace('\'', '"'));
        return PlcTestExamples.toScenario(node);
    }

    private static List<PlcTraceEvent> plantTrace(PlcRunResult result, String deviceId) {
        return result.trace().stream()
                .filter(event -> event.kind().equals("PLANT") && event.address().equals(deviceId))
                .toList();
    }

    @Test
    void closedLoopCylinderExampleRunsPassPathWithoutSensorScripts() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("closed-loop-cylinder-sort"));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false, "Q0.2", false, "Q0.3", false, "Q0.4", false,
                "Q0.5", false), result.outputs());
        assertEquals(Map.of("I0.0", false, "I0.1", true, "I0.2", false), result.inputs());
        assertEquals(Map.of("M20.1", false, "M20.2", false), result.memoryBits());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 610),
                new PlcOutputStats("Q0.1", 2, 200),
                new PlcOutputStats("Q0.2", 2, 200),
                new PlcOutputStats("Q0.3", 2, 200),
                new PlcOutputStats("Q0.4", 0, 0),
                new PlcOutputStats("Q0.5", 2, 210)), result.outputStats());

        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.1", true),
                new PlcTraceEvent(0, "PLANT", "cyl1", "RETRACTED"),
                new PlcTraceEvent(0, "PLANT", "cam1", "IDLE"),
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(110, "INPUT", "I0.1", false),
                new PlcTraceEvent(110, "PLANT", "cyl1", "EXTENDING"),
                new PlcTraceEvent(120, "INPUT", "I0.0", false),
                new PlcTraceEvent(300, "INPUT", "I0.2", true),
                new PlcTraceEvent(300, "PLANT", "cyl1", "EXTENDED"),
                new PlcTraceEvent(300, "OUTPUT", "Q0.1", false),
                new PlcTraceEvent(300, "OUTPUT", "Q0.5", true),
                new PlcTraceEvent(310, "PLANT", "cam1", "BUSY"),
                new PlcTraceEvent(510, "MEMORY", "M20.1", true),
                new PlcTraceEvent(510, "PLANT", "cam1", "PASS"),
                new PlcTraceEvent(510, "OUTPUT", "Q0.5", false),
                new PlcTraceEvent(510, "OUTPUT", "Q0.3", true),
                new PlcTraceEvent(510, "OUTPUT", "Q0.2", true),
                new PlcTraceEvent(520, "INPUT", "I0.2", false),
                new PlcTraceEvent(520, "PLANT", "cyl1", "RETRACTING"),
                new PlcTraceEvent(520, "MEMORY", "M20.1", false),
                new PlcTraceEvent(520, "PLANT", "cam1", "IDLE"),
                new PlcTraceEvent(710, "INPUT", "I0.1", true),
                new PlcTraceEvent(710, "PLANT", "cyl1", "RETRACTED"),
                new PlcTraceEvent(710, "OUTPUT", "Q0.3", false),
                new PlcTraceEvent(710, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(710, "OUTPUT", "Q0.2", false)), result.trace());

        assertEquals(List.of(
                new PlcPlantStats("cyl1", "CYLINDER", "RETRACTED", 1, 1, 400L, 0L,
                        null, null, null, null, null, null, null),
                new PlcPlantStats("cam1", "VISION_STATION", "IDLE", null, null, null, null,
                        1, 1, 0, 1.0, 200L, null, null)), result.plantStats());
        assertEquals(new PlcKpis(1, 1, 400, 0, 1, 1, 0, 1.0, 200, 0, 0), result.kpis());
    }

    @Test
    void closedLoopCylinderNgVariantDrivesRejectPusher() {
        ObjectNode node = PlcTestExamples.node("closed-loop-cylinder-sort");
        ((ObjectNode) node.at("/plant/devices/1")).put("passProbability", 0.0);
        PlcRunResult result = runner.run(PlcTestExamples.toScenario(node));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false, "Q0.2", false, "Q0.3", false, "Q0.4", false,
                "Q0.5", false), result.outputs());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 610),
                new PlcOutputStats("Q0.1", 2, 200),
                new PlcOutputStats("Q0.2", 2, 200),
                new PlcOutputStats("Q0.3", 0, 0),
                new PlcOutputStats("Q0.4", 2, 200),
                new PlcOutputStats("Q0.5", 2, 210)), result.outputStats());
        assertEquals(List.of(
                new PlcTraceEvent(510, "PLANT", "cam1", "NG"),
                new PlcTraceEvent(520, "PLANT", "cam1", "IDLE")), plantTrace(result, "cam1").stream()
                .filter(event -> event.tMs() >= 510)
                .toList());
        assertEquals(List.of(
                new PlcTraceEvent(510, "OUTPUT", "Q0.5", false),
                new PlcTraceEvent(510, "OUTPUT", "Q0.4", true),
                new PlcTraceEvent(510, "OUTPUT", "Q0.2", true),
                new PlcTraceEvent(710, "OUTPUT", "Q0.4", false),
                new PlcTraceEvent(710, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(710, "OUTPUT", "Q0.2", false)), result.trace().stream()
                .filter(event -> event.kind().equals("OUTPUT") && event.tMs() >= 510)
                .toList());
        assertEquals(List.of(new PlcTraceEvent(510, "MEMORY", "M20.2", true),
                new PlcTraceEvent(520, "MEMORY", "M20.2", false)), result.trace().stream()
                .filter(event -> event.kind().equals("MEMORY") && event.tMs() >= 500)
                .toList());
        assertTrue(result.trace().stream().noneMatch(event -> event.kind().equals("OUTPUT")
                && event.address().equals("Q0.3")));

        PlcPlantStats cam = result.plantStats().get(1);
        assertEquals("IDLE", cam.state());
        assertEquals(1, cam.inspections());
        assertEquals(0, cam.passCount());
        assertEquals(1, cam.ngCount());
        assertEquals(0.0, cam.yieldRate().doubleValue());
        assertEquals(new PlcKpis(1, 1, 400, 0, 1, 0, 1, 0.0, 200, 0, 0), result.kpis());
    }

    @Test
    void jitterAndPassDecisionAreDeterministicPerSeedAndWithinBounds() {
        PlcScenario scenario = jitterScenario(7);
        PlcRunResult first = runner.run(scenario);
        PlcRunResult second = runner.run(jitterScenario(7));
        assertEquals(first, second);

        long extendDuration = plantTrace(first, "cyl1").stream()
                .filter(event -> "EXTENDED".equals(event.value())).findFirst().orElseThrow().tMs()
                - plantTrace(first, "cyl1").stream()
                .filter(event -> "EXTENDING".equals(event.value())).findFirst().orElseThrow().tMs();
        assertTrue(extendDuration >= 150 && extendDuration <= 260, "extend duration " + extendDuration);

        PlcTraceEvent busy = plantTrace(first, "cam1").stream()
                .filter(event -> "BUSY".equals(event.value())).findFirst().orElseThrow();
        PlcTraceEvent resultEvent = plantTrace(first, "cam1").stream()
                .filter(event -> "PASS".equals(event.value()) || "NG".equals(event.value()))
                .findFirst().orElseThrow();
        long inspectionDuration = resultEvent.tMs() - busy.tMs();
        assertTrue(inspectionDuration >= 150 && inspectionDuration <= 260,
                "inspection duration " + inspectionDuration);

        PlcPlantStats cam = first.plantStats().get(1);
        assertEquals(1, cam.inspections());
        assertEquals(1, cam.passCount() + cam.ngCount());
        assertTrue(cam.yieldRate() == 0.0 || cam.yieldRate() == 1.0);
        assertEquals(1, first.kpis().inspections());
    }

    private static PlcScenario jitterScenario(int seed) {
        ObjectNode node = PlcTestExamples.node("closed-loop-cylinder-sort");
        node.with("plant").put("seed", seed);
        ObjectNode cyl = (ObjectNode) node.at("/plant/devices/0");
        cyl.put("strokeJitterMs", 50);
        ObjectNode cam = (ObjectNode) node.at("/plant/devices/1");
        cam.put("inspectionJitterMs", 50);
        cam.put("passProbability", 0.5);
        return PlcTestExamples.toScenario(node);
    }

    @Test
    void cylinderStallsWhenValvesReleaseMidStrokeAndResumes() {
        PlcRunResult result = runner.run(json("""
                {
                  'schemaVersion': '1.0', 'name': 'stall', 'scanCycleMs': 10, 'durationMs': 600,
                  'program': { 'id': 'stall_prog', 'rungs': [
                    { 'id': 'r_valve', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 110, 'kind': 'CLEAR_BIT', 'address': 'I0.0' },
                    { 'atMs': 220, 'kind': 'SET_BIT', 'address': 'I0.0' } ],
                  'plant': { 'devices': [
                    { 'id': 'cyl', 'kind': 'CYLINDER', 'extendOutput': 'Q0.0', 'extendedInput': 'I0.2',
                      'retractedInput': 'I0.1', 'strokeMs': 200 } ] }
                }
                """));

        assertEquals(List.of(
                new PlcTraceEvent(0, "PLANT", "cyl", "RETRACTED"),
                new PlcTraceEvent(10, "PLANT", "cyl", "EXTENDING"),
                new PlcTraceEvent(120, "PLANT", "cyl", "STALLED"),
                new PlcTraceEvent(230, "PLANT", "cyl", "EXTENDING"),
                new PlcTraceEvent(310, "PLANT", "cyl", "EXTENDED")), plantTrace(result, "cyl"));
        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.1", true),
                new PlcTraceEvent(0, "INPUT", "I0.0", true),
                new PlcTraceEvent(10, "INPUT", "I0.1", false),
                new PlcTraceEvent(110, "INPUT", "I0.0", false),
                new PlcTraceEvent(220, "INPUT", "I0.0", true),
                new PlcTraceEvent(310, "INPUT", "I0.2", true)), result.trace().stream()
                .filter(event -> event.kind().equals("INPUT"))
                .toList());
        assertEquals(List.of(new PlcPlantStats("cyl", "CYLINDER", "EXTENDED", 1, 0, 200L, 110L,
                null, null, null, null, null, null, null)), result.plantStats());
        assertEquals(new PlcKpis(1, 0, 200, 110, 0, 0, 0, null, 0, 0, 0), result.kpis());
        assertEquals(Map.of("Q0.0", true), result.outputs());
    }

    @Test
    void cylinderStartingExtendedRetractsToSensor() {
        PlcRunResult result = runner.run(json("""
                {
                  'schemaVersion': '1.0', 'name': 'retract', 'scanCycleMs': 10, 'durationMs': 200,
                  'program': { 'id': 'retract_prog', 'rungs': [
                    { 'id': 'r_retract', 'conditions': [ { 'address': 'I0.1' } ],
                      'output': { 'kind': 'SET', 'address': 'Q0.1' } } ] },
                  'plant': { 'devices': [
                    { 'id': 'cyl', 'kind': 'CYLINDER', 'extendOutput': 'Q0.0', 'retractOutput': 'Q0.1',
                      'extendedInput': 'I0.1', 'retractedInput': 'I0.0', 'strokeMs': 100,
                      'initialPosition': 'EXTENDED' } ] }
                }
                """));

        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.1", true),
                new PlcTraceEvent(0, "PLANT", "cyl", "EXTENDED"),
                new PlcTraceEvent(0, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(10, "INPUT", "I0.1", false),
                new PlcTraceEvent(10, "PLANT", "cyl", "RETRACTING"),
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(100, "PLANT", "cyl", "RETRACTED")), result.trace());
        assertEquals(List.of(new PlcPlantStats("cyl", "CYLINDER", "RETRACTED", 0, 1, 100L, 0L,
                null, null, null, null, null, null, null)), result.plantStats());
        assertEquals(Map.of("I0.0", true, "I0.1", false), result.inputs());
        assertEquals(Map.of("Q0.0", false, "Q0.1", true), result.outputs());
    }

    @Test
    void visionStationAbortsWhenTriggerDropsDuringInspection() {
        PlcRunResult result = runner.run(json("""
                {
                  'schemaVersion': '1.0', 'name': 'abort', 'scanCycleMs': 10, 'durationMs': 200,
                  'program': { 'id': 'abort_prog', 'rungs': [
                    { 'id': 'r_trigger', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 60, 'kind': 'CLEAR_BIT', 'address': 'I0.0' } ],
                  'plant': { 'devices': [
                    { 'id': 'cam', 'kind': 'VISION_STATION', 'triggerOutput': 'Q0.0', 'passBit': 'I0.1',
                      'ngBit': 'I0.2', 'inspectionMs': 100 } ] }
                }
                """));

        assertEquals(List.of(
                new PlcTraceEvent(0, "PLANT", "cam", "IDLE"),
                new PlcTraceEvent(10, "PLANT", "cam", "BUSY"),
                new PlcTraceEvent(70, "PLANT", "cam", "IDLE")), plantTrace(result, "cam"));
        PlcPlantStats cam = result.plantStats().get(0);
        assertEquals("IDLE", cam.state());
        assertEquals(0, cam.inspections());
        assertEquals(0, cam.passCount());
        assertEquals(0, cam.ngCount());
        assertNull(cam.yieldRate());
        assertEquals(50L, cam.busyMs());
        assertTrue(result.trace().stream().noneMatch(event -> event.kind().equals("INPUT")
                && (event.address().equals("I0.1") || event.address().equals("I0.2"))));
        assertNull(result.kpis().yieldRate());
    }

    @Test
    void visionStationZeroInspectionCompletesInTheScanItStarts() {
        PlcRunResult result = runner.run(json("""
                {
                  'schemaVersion': '1.0', 'name': 'instant', 'scanCycleMs': 10, 'durationMs': 50,
                  'program': { 'id': 'instant_prog', 'rungs': [
                    { 'id': 'r_trigger', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'events': [ { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' } ],
                  'plant': { 'devices': [
                    { 'id': 'cam', 'kind': 'VISION_STATION', 'triggerOutput': 'Q0.0', 'passBit': 'I0.1',
                      'ngBit': 'I0.2', 'inspectionMs': 0 } ] }
                }
                """));

        assertEquals(List.of(
                new PlcTraceEvent(0, "PLANT", "cam", "IDLE"),
                new PlcTraceEvent(0, "INPUT", "I0.0", true),
                new PlcTraceEvent(10, "PLANT", "cam", "BUSY"),
                new PlcTraceEvent(10, "INPUT", "I0.1", true),
                new PlcTraceEvent(10, "PLANT", "cam", "PASS")), result.trace().stream()
                .filter(event -> event.kind().equals("PLANT") || event.kind().equals("INPUT"))
                .toList());
        PlcPlantStats cam = result.plantStats().get(0);
        assertEquals("PASS", cam.state());
        assertEquals(1, cam.inspections());
        assertEquals(1, cam.passCount());
        assertEquals(1.0, cam.yieldRate().doubleValue());
        assertEquals(0L, cam.busyMs());
        assertEquals(Map.of("I0.0", true, "I0.1", true, "I0.2", false), result.inputs());
    }

    @Test
    void closedLoopConveyorExampleCountsPartsStopsOnBatchFullAndResets() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("closed-loop-conveyor-count"));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false), result.outputs());
        assertEquals(Map.of("I0.0", false, "I0.1", false, "I0.2", false), result.inputs());
        assertEquals(List.of(new PlcCounterState("C_Parts", "Q0.1", 3, "I0.2", 0, false)), result.counters());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 400),
                new PlcOutputStats("Q0.1", 2, 150)), result.outputStats());
        assertEquals(List.of(
                new PlcTraceEvent(0, "PLANT", "conv1", "STOPPED"),
                new PlcTraceEvent(50, "INPUT", "I0.0", true),
                new PlcTraceEvent(50, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(60, "PLANT", "conv1", "RUNNING"),
                new PlcTraceEvent(60, "INPUT", "I0.1", true),
                new PlcTraceEvent(70, "INPUT", "I0.0", false),
                new PlcTraceEvent(90, "INPUT", "I0.1", false),
                new PlcTraceEvent(250, "INPUT", "I0.1", true),
                new PlcTraceEvent(290, "INPUT", "I0.1", false),
                new PlcTraceEvent(450, "INPUT", "I0.1", true),
                new PlcTraceEvent(450, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(450, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(460, "INPUT", "I0.1", false),
                new PlcTraceEvent(460, "PLANT", "conv1", "STOPPED"),
                new PlcTraceEvent(600, "INPUT", "I0.2", true),
                new PlcTraceEvent(600, "OUTPUT", "Q0.1", false),
                new PlcTraceEvent(620, "INPUT", "I0.2", false)), result.trace());
        assertEquals(List.of(new PlcPlantStats("conv1", "CONVEYOR", "STOPPED", null, null, null, null,
                null, null, null, null, null, 3, 400L)), result.plantStats());
        assertEquals(new PlcKpis(0, 0, 0, 0, 0, 0, 0, null, 0, 3, 400), result.kpis());
    }

    @Test
    void conveyorWithoutResetKeepsBatchFullLatch() {
        ObjectNode node = PlcTestExamples.node("closed-loop-conveyor-count");
        node.withArray("events").remove(1);
        PlcRunResult result = runner.run(PlcTestExamples.toScenario(node));

        assertEquals(Map.of("Q0.0", false, "Q0.1", true), result.outputs());
        assertEquals(List.of(new PlcCounterState("C_Parts", "Q0.1", 3, "I0.2", 3, true)), result.counters());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 400),
                new PlcOutputStats("Q0.1", 1, 250)), result.outputStats());
        assertEquals(new PlcKpis(0, 0, 0, 0, 0, 0, 0, null, 0, 3, 400), result.kpis());
    }

    @Test
    void conveyorRestartResetsPhaseAndOffsetDelaysFirstPart() {
        PlcRunResult result = runner.run(json("""
                {
                  'schemaVersion': '1.0', 'name': 'restart', 'scanCycleMs': 10, 'durationMs': 500,
                  'program': { 'id': 'restart_prog', 'rungs': [
                    { 'id': 'r_run', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 130, 'kind': 'CLEAR_BIT', 'address': 'I0.0' },
                    { 'atMs': 200, 'kind': 'SET_BIT', 'address': 'I0.0' } ],
                  'plant': { 'devices': [
                    { 'id': 'conv', 'kind': 'CONVEYOR', 'runOutput': 'Q0.0', 'partSensor': 'I0.1',
                      'spacingMs': 200, 'presentMs': 40, 'offsetMs': 50 } ] }
                }
                """));

        List<PlcTraceEvent> sensor = result.trace().stream()
                .filter(event -> event.kind().equals("INPUT") && event.address().equals("I0.1"))
                .toList();
        assertEquals(List.of(
                new PlcTraceEvent(50, "INPUT", "I0.1", true),
                new PlcTraceEvent(90, "INPUT", "I0.1", false),
                new PlcTraceEvent(250, "INPUT", "I0.1", true),
                new PlcTraceEvent(290, "INPUT", "I0.1", false),
                new PlcTraceEvent(450, "INPUT", "I0.1", true),
                new PlcTraceEvent(490, "INPUT", "I0.1", false)), sensor);
        assertEquals(List.of(
                new PlcTraceEvent(0, "PLANT", "conv", "STOPPED"),
                new PlcTraceEvent(10, "PLANT", "conv", "RUNNING"),
                new PlcTraceEvent(140, "PLANT", "conv", "STOPPED"),
                new PlcTraceEvent(210, "PLANT", "conv", "RUNNING")), plantTrace(result, "conv"));
        PlcPlantStats conv = result.plantStats().get(0);
        assertEquals("RUNNING", conv.state());
        assertEquals(3, conv.partsDetected());
        assertEquals(430L, conv.runningMs());
        assertEquals(3, result.kpis().partsDetected());
        assertEquals(430L, result.kpis().conveyorRunningMs());
    }

    @Test
    void scenariosWithoutPlantOmitPlantResults() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("start-stop-self-hold"));
        assertNull(result.plantStats());
        assertNull(result.kpis());
        assertFalse(result.trace().stream().anyMatch(event -> event.kind().equals("PLANT")));
    }

    @Test
    void plantEngineIsDeterministicAcrossRunsAndSerializesIdentically() throws Exception {
        PlcScenario scenario = PlcTestExamples.scenario("closed-loop-cylinder-sort");
        PlcRunResult first = runner.run(scenario);
        PlcRunResult second = runner.run(PlcTestExamples.scenario("closed-loop-cylinder-sort"));
        assertEquals(first, second);
        assertEquals(ScenarioTestFiles.mapper().writeValueAsString(first),
                ScenarioTestFiles.mapper().writeValueAsString(second));
        assertNotNull(first.kpis());
    }
}
