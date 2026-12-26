package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.PlcTestExamples;
import com.virtualpath.sim.support.ScenarioTestFiles;

class PlcRunnerTest {

    private final PlcRunner runner = new PlcRunner();

    private static PlcScenario json(String singleQuotedJson) {
        ObjectNode node = ScenarioTestFiles.json(singleQuotedJson.replace('\'', '"'));
        return PlcTestExamples.toScenario(node);
    }

    private static PlcRunResult run(String json) {
        return new PlcRunner().run(json(json));
    }

    private static List<PlcTraceEvent> traceOf(PlcRunResult result, String kind, String address) {
        return result.trace().stream()
                .filter(event -> event.kind().equals(kind) && event.address().equals(address))
                .toList();
    }

    @Test
    void selfHoldExampleLatchesUntilStopPressed() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("start-stop-self-hold"));

        assertEquals(101, result.scanCount());
        assertEquals(10, result.scanCycleMs());
        assertEquals(Map.of("Q0.0", false, "Q0.1", false), result.outputs());
        assertEquals(Map.of("I0.0", false, "I0.1", false), result.inputs());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 400),
                new PlcOutputStats("Q0.1", 2, 400)), result.outputStats());
        assertEquals(List.of(
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(180, "INPUT", "I0.0", false),
                new PlcTraceEvent(500, "INPUT", "I0.1", true),
                new PlcTraceEvent(500, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(500, "OUTPUT", "Q0.1", false),
                new PlcTraceEvent(580, "INPUT", "I0.1", false)), result.trace());
    }

    @Test
    void counterBatchExampleCountsRisingEdgesAndResets() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("counter-batch"));

        assertEquals(Map.of("Q0.0", false), result.outputs());
        assertEquals(List.of(new PlcCounterState("C_Parts", "Q0.0", 3, "I0.1", 0, false)), result.counters());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 2, 300)), result.outputStats());
        assertEquals(List.of(
                new PlcTraceEvent(400, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(700, "OUTPUT", "Q0.0", false)), traceOf(result, "OUTPUT", "Q0.0"));
    }

    @Test
    void counterHoldsDoneUntilResetAndCountsEachLevelOnlyOnce() {
        ObjectNode noReset = PlcTestExamples.node("counter-batch");
        noReset.withArray("events").remove(3);
        PlcRunResult filled = runner.run(PlcTestExamples.toScenario(noReset));
        assertEquals(Map.of("Q0.0", true), filled.outputs());
        assertEquals(List.of(new PlcCounterState("C_Parts", "Q0.0", 3, "I0.1", 3, true)), filled.counters());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 1, 800)), filled.outputStats());

        PlcRunResult longPulse = run("""
                {
                  'schemaVersion': '1.0', 'name': 'long pulse', 'scanCycleMs': 10, 'durationMs': 600,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'CTU', 'name': 'C1', 'preset': 2, 'address': 'Q0.0' } } ] },
                  'events': [ { 'atMs': 100, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 400 } ]
                }
                """);
        assertEquals(List.of(new PlcCounterState("C1", "Q0.0", 2, null, 1, false)), longPulse.counters());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 0, 0)), longPulse.outputStats());
    }

    @Test
    void tonTimerTurnsOnAfterPresetMeasuredFromTrueScan() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'ton', 'scanCycleMs': 10, 'durationMs': 400,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'TON', 'name': 'T1', 'presetMs': 50, 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 20, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 200, 'kind': 'CLEAR_BIT', 'address': 'I0.0' } ]
                }
                """);

        assertEquals(List.of(
                new PlcTraceEvent(20, "INPUT", "I0.0", true),
                new PlcTraceEvent(70, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(200, "INPUT", "I0.0", false),
                new PlcTraceEvent(200, "OUTPUT", "Q0.0", false)), result.trace());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 2, 130)), result.outputStats());
        assertEquals(List.of(new PlcTimerState("T1", "TON", "Q0.0", 50, 0, false)), result.timers());
    }

    @Test
    void tonTimerStartsFromZeroWhenInputTurnsOnAgain() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'ton restart', 'scanCycleMs': 10, 'durationMs': 300,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'TON', 'name': 'T1', 'presetMs': 50, 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'PULSE_BIT', 'address': 'I0.0', 'durationMs': 30 },
                    { 'atMs': 100, 'kind': 'SET_BIT', 'address': 'I0.0' } ]
                }
                """);
        // First pulse: 0 -> 30 (too short, timer never done). Second true at 100 -> Q0.0 on at 150.
        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.0", true),
                new PlcTraceEvent(30, "INPUT", "I0.0", false),
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(150, "OUTPUT", "Q0.0", true)), result.trace());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 1, 150)), result.outputStats());
        assertEquals(List.of(new PlcTimerState("T1", "TON", "Q0.0", 50, 50, true)), result.timers());
    }

    @Test
    void tonWithZeroPresetTurnsOnInTheSameScan() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'ton zero', 'scanCycleMs': 10, 'durationMs': 20,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'TON', 'name': 'T1', 'presetMs': 0, 'address': 'Q0.0' } } ] },
                  'events': [ { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' } ]
                }
                """);
        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.0", true),
                new PlcTraceEvent(0, "OUTPUT", "Q0.0", true)), result.trace());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 1, 20)), result.outputStats());
        assertEquals(List.of(new PlcTimerState("T1", "TON", "Q0.0", 0, 0, true)), result.timers());
    }

    @Test
    void tofTimerHoldsOutputForPresetAfterFallingEdge() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'tof', 'scanCycleMs': 10, 'durationMs': 200,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'TOF', 'name': 'T2', 'presetMs': 50, 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 100, 'kind': 'CLEAR_BIT', 'address': 'I0.0' } ]
                }
                """);
        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.0", true),
                new PlcTraceEvent(0, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(100, "INPUT", "I0.0", false),
                new PlcTraceEvent(150, "OUTPUT", "Q0.0", false)), result.trace());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 2, 150)), result.outputStats());
        assertEquals(List.of(new PlcTimerState("T2", "TOF", "Q0.0", 50, 50, false)), result.timers());
    }

    @Test
    void tofWithZeroPresetFallsWithTheInput() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'tof zero', 'scanCycleMs': 10, 'durationMs': 200,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'TOF', 'name': 'T2', 'presetMs': 0, 'address': 'Q0.0' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'SET_BIT', 'address': 'I0.0' },
                    { 'atMs': 100, 'kind': 'CLEAR_BIT', 'address': 'I0.0' } ]
                }
                """);
        assertEquals(List.of(
                new PlcTraceEvent(0, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.0", false)), traceOf(result, "OUTPUT", "Q0.0"));
        assertEquals(List.of(new PlcOutputStats("Q0.0", 2, 100)), result.outputStats());
    }

    @Test
    void comparisonContactsSetResetAndCoilsEvaluateDataBlocksBigEndian() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'cmp', 'scanCycleMs': 10, 'durationMs': 50,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r_set', 'conditions': [ { 'address': 'DB1.DBW0', 'op': '>=', 'value': 10 } ],
                      'output': { 'kind': 'SET', 'address': 'M0.0' } },
                    { 'id': 'r_reset', 'conditions': [ { 'address': 'DB1.DBW0', 'op': '<', 'value': 10 } ],
                      'output': { 'kind': 'RESET', 'address': 'M0.0' } },
                    { 'id': 'r_byte', 'conditions': [ { 'address': 'DB1.DBB4', 'op': '==', 'value': 255 } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } },
                    { 'id': 'r_dword', 'conditions': [ { 'address': 'DB1.DBD2', 'op': '==', 'value': 4294967295 } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.1' } },
                    { 'id': 'r_flags', 'conditions': [ { 'address': 'DB1.DBW0', 'op': '!=', 'value': 12, 'normallyClosed': true } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.2' } } ] },
                  'events': [
                    { 'atMs': 0, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 5 },
                    { 'atMs': 10, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 12 },
                    { 'atMs': 20, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBW0', 'value': 3 },
                    { 'atMs': 30, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBB4', 'value': 255 },
                    { 'atMs': 40, 'kind': 'WRITE_VALUE', 'address': 'DB1.DBD2', 'value': 4294967295 } ]
                }
                """);

        assertEquals(Map.of("Q0.0", true, "Q0.1", true, "Q0.2", false), result.outputs());
        assertEquals(Map.of("M0.0", false), result.memoryBits());
        assertEquals(List.of(new PlcTraceEvent(10, "OUTPUT", "M0.0", true),
                new PlcTraceEvent(20, "OUTPUT", "M0.0", false)), traceOf(result, "OUTPUT", "M0.0"));
        // DB1 words: DBW0=3, word1=0, DBB4=255 (high byte of word2), words 4..5 = 0xFFFFFFFF.
        assertEquals(Map.of("DB1", List.of(3, 0, 0xFF00, 0, 0xFFFF, 0xFFFF)), result.dataBlocks());
        // normallyClosed on a comparison inverts it: NC(DBW0 != 12) is true only while DBW0 == 12 (t=10..19).
        List<PlcTraceEvent> flagTrace = traceOf(result, "OUTPUT", "Q0.2");
        assertEquals(List.of(
                new PlcTraceEvent(10, "OUTPUT", "Q0.2", true),
                new PlcTraceEvent(20, "OUTPUT", "Q0.2", false)), flagTrace);
    }

    @Test
    void visionHandshakeExampleMatchesProtocolLayout() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("vision-recipe-handshake"));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false), result.outputs());
        assertEquals(Map.of("M10.0", false, "M10.1", false, "M10.2", false, "M10.3", false), result.memoryBits());
        assertEquals(Map.of(), result.inputs());

        List<Integer> expectedRecipe = List.of(7, 1, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111, 112,
                113, 114);
        assertEquals(Map.of("DB1", expectedRecipe, "DB2", List.of(0)), result.dataBlocks());
        assertEquals(List.of(
                new PlcTimerState("T_AckDelay", "TON", "M10.2", 30, 0, false),
                new PlcTimerState("T_Buzzer", "TOF", "Q0.1", 120, 120, false)), result.timers());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 150),
                new PlcOutputStats("Q0.1", 2, 270)), result.outputStats());

        assertEquals(List.of(
                new PlcTraceEvent(20, "OUTPUT", "M10.1", true),
                new PlcTraceEvent(50, "OUTPUT", "M10.2", true),
                new PlcTraceEvent(200, "OUTPUT", "M10.1", false),
                new PlcTraceEvent(200, "OUTPUT", "M10.2", false),
                new PlcTraceEvent(300, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(300, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(450, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(570, "OUTPUT", "Q0.1", false)), result.trace().stream()
                .filter(event -> event.kind().equals("OUTPUT"))
                .toList());
        assertEquals(16, result.trace().stream()
                .filter(event -> event.kind().equals("DB") && event.tMs() == 0)
                .count());
        assertEquals(List.of(
                new PlcTraceEvent(300, "DB", "DB2.DBW0", 3),
                new PlcTraceEvent(450, "DB", "DB2.DBW0", 0)), traceOf(result, "DB", "DB2.DBW0"));
        assertTrue(traceOf(result, "OUTPUT", "M10.3").isEmpty());
    }

    @Test
    void visionHandshakeReportsNgWhenRecipeIdIsZero() {
        ObjectNode node = PlcTestExamples.node("vision-recipe-handshake");
        ((ObjectNode) node.withArray("events").get(0)).put("value", 0);
        PlcRunResult result = runner.run(PlcTestExamples.toScenario(node));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false), result.outputs());
        assertEquals(Map.of("M10.0", false, "M10.1", false, "M10.2", false, "M10.3", false), result.memoryBits());
        assertEquals(List.of(
                new PlcTraceEvent(20, "OUTPUT", "M10.1", true),
                new PlcTraceEvent(20, "OUTPUT", "M10.3", true),
                new PlcTraceEvent(200, "OUTPUT", "M10.1", false),
                new PlcTraceEvent(200, "OUTPUT", "M10.3", false)), result.trace().stream()
                .filter(event -> event.kind().equals("OUTPUT")
                        && (event.address().startsWith("M10.")))
                .toList());
        assertEquals(List.of(
                new PlcTimerState("T_AckDelay", "TON", "M10.2", 30, 0, false),
                new PlcTimerState("T_Buzzer", "TOF", "Q0.1", 120, 120, false)), result.timers());
        assertEquals(0, result.dataBlocks().get("DB1").get(0));
    }

    @Test
    void cylinderVisionSortPassPathMatchesTimeline() {
        PlcRunResult result = runner.run(PlcTestExamples.scenario("cylinder-vision-sort"));

        assertEquals(Map.of("Q0.0", false, "Q0.1", false, "Q0.2", false, "Q0.3", false, "Q0.4", false,
                "Q0.5", false), result.outputs());
        assertEquals(Map.of("M20.1", false, "M20.2", false), result.memoryBits());
        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 620),
                new PlcOutputStats("Q0.1", 2, 220),
                new PlcOutputStats("Q0.2", 2, 200),
                new PlcOutputStats("Q0.3", 2, 200),
                new PlcOutputStats("Q0.4", 0, 0),
                new PlcOutputStats("Q0.5", 2, 200)), result.outputStats());
        assertEquals(List.of(
                new PlcTraceEvent(0, "INPUT", "I0.1", true),
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.1", true),
                new PlcTraceEvent(120, "INPUT", "I0.0", false),
                new PlcTraceEvent(120, "INPUT", "I0.1", false),
                new PlcTraceEvent(320, "INPUT", "I0.2", true),
                new PlcTraceEvent(320, "OUTPUT", "Q0.1", false),
                new PlcTraceEvent(320, "OUTPUT", "Q0.5", true),
                new PlcTraceEvent(520, "MEMORY", "M20.1", true),
                new PlcTraceEvent(520, "OUTPUT", "Q0.5", false),
                new PlcTraceEvent(520, "OUTPUT", "Q0.3", true),
                new PlcTraceEvent(520, "OUTPUT", "Q0.2", true),
                new PlcTraceEvent(540, "INPUT", "I0.2", false),
                new PlcTraceEvent(720, "INPUT", "I0.1", true),
                new PlcTraceEvent(720, "OUTPUT", "Q0.3", false),
                new PlcTraceEvent(720, "OUTPUT", "M20.1", false),
                new PlcTraceEvent(720, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(720, "OUTPUT", "Q0.2", false)), result.trace());
    }

    @Test
    void cylinderVisionSortNgPathDrivesRejectPusher() {
        ObjectNode node = PlcTestExamples.node("cylinder-vision-sort");
        for (var event : node.withArray("events")) {
            if (event.get("atMs").asLong() == 520) {
                ((ObjectNode) event).put("address", "M20.2");
            }
        }
        PlcRunResult result = runner.run(PlcTestExamples.toScenario(node));

        assertEquals(List.of(
                new PlcOutputStats("Q0.0", 2, 620),
                new PlcOutputStats("Q0.1", 2, 220),
                new PlcOutputStats("Q0.2", 2, 200),
                new PlcOutputStats("Q0.3", 0, 0),
                new PlcOutputStats("Q0.4", 2, 200),
                new PlcOutputStats("Q0.5", 2, 200)), result.outputStats());
        assertEquals(Map.of("M20.1", false, "M20.2", false), result.memoryBits());
        List<PlcTraceEvent> late = result.trace().stream().filter(event -> event.tMs() >= 520).toList();
        assertEquals(List.of(
                new PlcTraceEvent(520, "MEMORY", "M20.2", true),
                new PlcTraceEvent(520, "OUTPUT", "Q0.5", false),
                new PlcTraceEvent(520, "OUTPUT", "Q0.4", true),
                new PlcTraceEvent(520, "OUTPUT", "Q0.2", true),
                new PlcTraceEvent(540, "INPUT", "I0.2", false),
                new PlcTraceEvent(720, "INPUT", "I0.1", true),
                new PlcTraceEvent(720, "OUTPUT", "Q0.4", false),
                new PlcTraceEvent(720, "OUTPUT", "M20.2", false),
                new PlcTraceEvent(720, "OUTPUT", "Q0.0", false),
                new PlcTraceEvent(720, "OUTPUT", "Q0.2", false)), late);
        assertTrue(traceOf(result, "OUTPUT", "Q0.3").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = { "start-stop-self-hold", "counter-batch", "vision-recipe-handshake",
            "cylinder-vision-sort", "closed-loop-cylinder-sort", "closed-loop-conveyor-count" })
    void examplesAreDeterministicAndSerializeIdentically(String exampleId) throws Exception {
        PlcScenario scenario = PlcTestExamples.scenario(exampleId);
        PlcRunResult first = runner.run(scenario);
        PlcRunResult second = new PlcRunner().run(PlcTestExamples.scenario(exampleId));
        assertEquals(first, second);
        var mapper = ScenarioTestFiles.mapper();
        assertEquals(mapper.writeValueAsString(first), mapper.writeValueAsString(second));
    }

    @Test
    void defaultScanCycleIsTenMsAndTrailingRemainderCountsForOnTime() {
        PlcRunResult result = run("""
                {
                  'schemaVersion': '1.0', 'name': 'tail', 'durationMs': 105,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'I0.0' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] },
                  'events': [ { 'atMs': 100, 'kind': 'SET_BIT', 'address': 'I0.0' } ]
                }
                """);
        assertEquals(10, result.scanCycleMs());
        assertEquals(11, result.scanCount());
        assertEquals(List.of(
                new PlcTraceEvent(100, "INPUT", "I0.0", true),
                new PlcTraceEvent(100, "OUTPUT", "Q0.0", true)), result.trace());
        assertEquals(List.of(new PlcOutputStats("Q0.0", 1, 5)), result.outputStats());
    }

    @Test
    void traceLimitIsEnforced() {
        PlcScenario scenario = json("""
                {
                  'schemaVersion': '1.0', 'name': 'oscillator', 'scanCycleMs': 1, 'durationMs': 150000,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'Q0.0', 'normallyClosed': true } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] }
                }
                """);
        PlcScenarioException ex = assertThrows(PlcScenarioException.class, () -> runner.run(scenario));
        assertEquals("PLC scenario exceeded the trace limit.", ex.getMessage());
        assertEquals(1, ex.details().size());
        assertTrue(ex.details().get(0).contains("100000"), ex.details().get(0));
    }

    @Test
    void runnerRejectsInvalidScenariosBeforeExecuting() {
        PlcScenario scenario = json("""
                {
                  'schemaVersion': '1.0', 'name': 'invalid', 'durationMs': 100,
                  'program': { 'id': 'p', 'rungs': [
                    { 'id': 'r1', 'conditions': [ { 'address': 'Q0.8' } ],
                      'output': { 'kind': 'COIL', 'address': 'Q0.0' } } ] }
                }
                """);
        PlcScenarioException ex = assertThrows(PlcScenarioException.class, () -> runner.run(scenario));
        assertEquals("PLC scenario validation failed.", ex.getMessage());
        assertFalse(ex.details().isEmpty());
        assertTrue(ex.details().get(0).contains("program.rungs[0].conditions[0].address"), ex.details().get(0));
    }
}
