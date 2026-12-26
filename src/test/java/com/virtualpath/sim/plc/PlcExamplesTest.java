package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.virtualpath.sim.support.PlcTestExamples;
import com.virtualpath.sim.support.ScenarioTestFiles;

class PlcExamplesTest {

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    @Test
    void loadsBundledExamplesInListingOrderWithSummaries() {
        PlcExamples examples = PlcExamples.load(mapper);

        assertEquals(PlcTestExamples.IDS, examples.ids());
        List<PlcExampleSummary> summaries = examples.summaries();
        assertEquals(6, summaries.size());

        assertEquals(new PlcExampleSummary(
                "start-stop-self-hold",
                "启动-保持-停止（自锁回路）",
                summaries.get(0).description(),
                1000,
                10,
                2,
                2), summaries.get(0));
        assertEquals(1, summaries.get(1).rungCount());
        assertEquals(4, summaries.get(1).eventCount());
        assertEquals(8, summaries.get(2).rungCount());
        assertEquals(20, summaries.get(2).eventCount());
        assertEquals(13, summaries.get(3).rungCount());
        assertEquals(7, summaries.get(3).eventCount());
        assertEquals(1000, summaries.get(3).durationMs());
        assertEquals(10, summaries.get(3).scanCycleMs());
        assertEquals("closed-loop-cylinder-sort", summaries.get(4).id());
        assertEquals(13, summaries.get(4).rungCount());
        assertEquals(1, summaries.get(4).eventCount());
        assertEquals(1000, summaries.get(4).durationMs());
        assertEquals("closed-loop-conveyor-count", summaries.get(5).id());
        assertEquals(3, summaries.get(5).rungCount());
        assertEquals(2, summaries.get(5).eventCount());
        assertEquals(700, summaries.get(5).durationMs());
        for (PlcExampleSummary summary : summaries) {
            assertFalse(summary.name().isBlank());
            assertFalse(summary.description().isBlank());
        }
    }

    @Test
    void getReturnsTheSameDocumentAsTheBundledResource() {
        PlcExamples examples = PlcExamples.load(mapper);
        for (String id : PlcTestExamples.IDS) {
            assertEquals(PlcTestExamples.scenario(id), examples.get(id), id);
        }
    }

    @Test
    void getUnknownIdThrowsNotFound() {
        PlcExamples examples = PlcExamples.load(mapper);
        PlcExampleNotFoundException ex = assertThrows(PlcExampleNotFoundException.class,
                () -> examples.get("does-not-exist"));
        assertTrue(ex.getMessage().contains("does-not-exist"));
    }

    @Test
    void examplesRoundTripThroughJsonWithoutNullFields() throws Exception {
        PlcExamples examples = PlcExamples.load(mapper);
        for (String id : PlcTestExamples.IDS) {
            PlcScenario scenario = examples.get(id);
            String serialized = mapper.writeValueAsString(scenario);
            assertEquals(scenario, mapper.readValue(serialized, PlcScenario.class), id);
            JsonNode tree = mapper.readTree(serialized);
            assertNoNulls(tree, id);
        }
    }

    @Test
    void contractExamplesMirrorBundledResources() {
        assertEquals(ScenarioTestFiles.example("plc-scenario-cylinder-sort.json"),
                PlcTestExamples.node("cylinder-vision-sort"));
        assertEquals(ScenarioTestFiles.example("plc-scenario-vision-handshake.json"),
                PlcTestExamples.node("vision-recipe-handshake"));
        assertEquals(ScenarioTestFiles.example("plc-scenario-closed-loop-cylinder-sort.json"),
                PlcTestExamples.node("closed-loop-cylinder-sort"));
        assertEquals(ScenarioTestFiles.example("plc-scenario-closed-loop-conveyor-count.json"),
                PlcTestExamples.node("closed-loop-conveyor-count"));
    }

    @Test
    void everyExampleValidatesAndRuns() {
        PlcExamples examples = PlcExamples.load(mapper);
        PlcRunner runner = new PlcRunner();
        java.util.Map<String, Integer> expectedScans = java.util.Map.of(
                "start-stop-self-hold", 101,
                "counter-batch", 121,
                "vision-recipe-handshake", 71,
                "cylinder-vision-sort", 101,
                "closed-loop-cylinder-sort", 101,
                "closed-loop-conveyor-count", 71);
        for (String id : PlcTestExamples.IDS) {
            PlcScenario scenario = examples.get(id);
            assertEquals(List.of(), PlcValidator.validate(scenario), id);
            PlcRunResult result = runner.run(scenario);
            assertEquals(expectedScans.get(id), result.scanCount(), id);
            assertEquals(scenario.name(), result.name(), id);
            assertEquals("1.0", result.schemaVersion(), id);
        }
    }

    private static void assertNoNulls(JsonNode node, String path) {
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                assertFalse(entry.getValue().isNull(), "null value at " + path + "." + entry.getKey());
                assertNoNulls(entry.getValue(), path + "." + entry.getKey());
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertFalse(node.get(i).isNull(), "null value at " + path + "[" + i + "]");
                assertNoNulls(node.get(i), path + "[" + i + "]");
            }
        }
    }
}
