package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * End-to-end HTTP tests for {@code /api/v1/plc}: listing and fetching built-in examples, running
 * them and inline scenarios, deterministic responses, validation errors and unknown example ids.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PlcScenarioControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void listsBundledExamplesWithSummaries() throws Exception {
        mockMvc.perform(get("/api/v1/plc/examples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(6)))
                .andExpect(jsonPath("$[0].id").value("start-stop-self-hold"))
                .andExpect(jsonPath("$[0].durationMs").value(1000))
                .andExpect(jsonPath("$[0].scanCycleMs").value(10))
                .andExpect(jsonPath("$[0].rungCount").value(2))
                .andExpect(jsonPath("$[0].eventCount").value(2))
                .andExpect(jsonPath("$[1].id").value("counter-batch"))
                .andExpect(jsonPath("$[2].id").value("vision-recipe-handshake"))
                .andExpect(jsonPath("$[2].rungCount").value(8))
                .andExpect(jsonPath("$[3].id").value("cylinder-vision-sort"))
                .andExpect(jsonPath("$[3].rungCount").value(13))
                .andExpect(jsonPath("$[3].eventCount").value(7))
                .andExpect(jsonPath("$[4].id").value("closed-loop-cylinder-sort"))
                .andExpect(jsonPath("$[4].rungCount").value(13))
                .andExpect(jsonPath("$[4].eventCount").value(1))
                .andExpect(jsonPath("$[5].id").value("closed-loop-conveyor-count"))
                .andExpect(jsonPath("$[5].rungCount").value(3))
                .andExpect(jsonPath("$[5].eventCount").value(2));
    }

    @Test
    void fetchedExampleRunsUnchangedAndIsDeterministic() throws Exception {
        MvcResult fetched = mockMvc.perform(get("/api/v1/plc/examples/cylinder-vision-sort"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.program.id").value("cylinder_vision_sort"))
                .andExpect(jsonPath("$.program.rungs", hasSize(13)))
                .andExpect(jsonPath("$.events", hasSize(7)))
                .andReturn();
        byte[] body = fetched.getResponse().getContentAsByteArray();

        MvcResult first = mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.scanCycleMs").value(10))
                .andExpect(jsonPath("$.scanCount").value(101))
                .andExpect(jsonPath("$.outputs['Q0.0']").value(false))
                .andExpect(jsonPath("$.outputs['Q0.4']").value(false))
                .andExpect(jsonPath("$.outputs['Q0.5']").value(false))
                .andExpect(jsonPath("$.memoryBits['M20.1']").value(false))
                .andExpect(jsonPath("$.outputStats", hasSize(6)))
                .andExpect(jsonPath("$.outputStats[0].address").value("Q0.0"))
                .andExpect(jsonPath("$.outputStats[0].transitions").value(2))
                .andExpect(jsonPath("$.outputStats[0].onMs").value(620))
                .andExpect(jsonPath("$.outputStats[3].address").value("Q0.3"))
                .andExpect(jsonPath("$.outputStats[3].onMs").value(200))
                .andExpect(jsonPath("$.trace", hasSize(19)))
                .andExpect(jsonPath("$.trace[2].tMs").value(100))
                .andExpect(jsonPath("$.trace[2].kind").value("OUTPUT"))
                .andExpect(jsonPath("$.trace[2].address").value("Q0.0"))
                .andExpect(jsonPath("$.trace[2].value").value(true))
                .andReturn();
        MvcResult second = mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(
                objectMapper.readTree(first.getResponse().getContentAsByteArray()),
                objectMapper.readTree(second.getResponse().getContentAsByteArray()));
    }

    @Test
    void visionHandshakeExampleExposesProtocolMemoryLayout() throws Exception {
        MvcResult fetched = mockMvc.perform(get("/api/v1/plc/examples/vision-recipe-handshake"))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult run = mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(fetched.getResponse().getContentAsByteArray()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outputs['Q0.0']").value(false))
                .andExpect(jsonPath("$.outputs['Q0.1']").value(false))
                .andExpect(jsonPath("$.memoryBits['M10.1']").value(false))
                .andExpect(jsonPath("$.memoryBits['M10.2']").value(false))
                .andExpect(jsonPath("$.memoryBits['M10.3']").value(false))
                .andExpect(jsonPath("$.timers", hasSize(2)))
                .andExpect(jsonPath("$.timers[0].name").value("T_AckDelay"))
                .andExpect(jsonPath("$.timers[0].kind").value("TON"))
                .andExpect(jsonPath("$.timers[0].outputAddress").value("M10.2"))
                .andExpect(jsonPath("$.timers[1].name").value("T_Buzzer"))
                .andExpect(jsonPath("$.timers[1].kind").value("TOF"))
                .andExpect(jsonPath("$.timers[1].presetMs").value(120))
                .andExpect(jsonPath("$.outputStats[1].address").value("Q0.1"))
                .andExpect(jsonPath("$.outputStats[1].onMs").value(270))
                .andReturn();

        JsonNode result = objectMapper.readTree(run.getResponse().getContentAsByteArray());
        JsonNode recipe = result.at("/dataBlocks/DB1");
        assertEquals(16, recipe.size());
        assertEquals(7, recipe.get(0).asInt());
        assertEquals(1, recipe.get(1).asInt());
        assertEquals(114, recipe.get(15).asInt());
        assertEquals(1, result.at("/dataBlocks/DB2").size());
        assertEquals(0, result.at("/dataBlocks/DB2/0").asInt());

        JsonNode ackOn = null;
        JsonNode completeOn = null;
        JsonNode buzzerOff = null;
        for (JsonNode entry : result.withArray("trace")) {
            if ("OUTPUT".equals(entry.get("kind").asText()) && "M10.1".equals(entry.get("address").asText())
                    && entry.get("value").asBoolean()) {
                ackOn = entry;
            }
            if ("OUTPUT".equals(entry.get("kind").asText()) && "M10.2".equals(entry.get("address").asText())
                    && entry.get("value").asBoolean()) {
                completeOn = entry;
            }
            if ("OUTPUT".equals(entry.get("kind").asText()) && "Q0.1".equals(entry.get("address").asText())
                    && !entry.get("value").asBoolean()) {
                buzzerOff = entry;
            }
        }
        assertTrue(ackOn != null && ackOn.get("tMs").asLong() == 20);
        assertTrue(completeOn != null && completeOn.get("tMs").asLong() == 50);
        assertTrue(buzzerOff != null && buzzerOff.get("tMs").asLong() == 570);
    }

    @Test
    void runsInlineScenarioAndReturnsTraceAndStats() throws Exception {
        String scenario = """
                {
                  "schemaVersion": "1.0",
                  "name": "inline pulse",
                  "scanCycleMs": 10,
                  "durationMs": 100,
                  "program": { "id": "p", "rungs": [
                    { "id": "r1", "conditions": [ { "address": "I0.0" } ],
                      "output": { "kind": "COIL", "address": "Q0.0" } } ] },
                  "events": [ { "atMs": 0, "kind": "PULSE_BIT", "address": "I0.0", "durationMs": 50 } ]
                }
                """;
        mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(scenario))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.name").value("inline pulse"))
                .andExpect(jsonPath("$.durationMs").value(100))
                .andExpect(jsonPath("$.scanCycleMs").value(10))
                .andExpect(jsonPath("$.scanCount").value(11))
                .andExpect(jsonPath("$.outputs['Q0.0']").value(false))
                .andExpect(jsonPath("$.inputs['I0.0']").value(false))
                .andExpect(jsonPath("$.plantStats").doesNotExist())
                .andExpect(jsonPath("$.kpis").doesNotExist())
                .andExpect(jsonPath("$.outputStats[0].address").value("Q0.0"))
                .andExpect(jsonPath("$.outputStats[0].transitions").value(2))
                .andExpect(jsonPath("$.outputStats[0].onMs").value(50))
                .andExpect(jsonPath("$.trace", hasSize(4)))
                .andExpect(jsonPath("$.trace[0].tMs").value(0))
                .andExpect(jsonPath("$.trace[0].kind").value("INPUT"))
                .andExpect(jsonPath("$.trace[0].value").value(true))
                .andExpect(jsonPath("$.trace[1].kind").value("OUTPUT"))
                .andExpect(jsonPath("$.trace[1].address").value("Q0.0"))
                .andExpect(jsonPath("$.trace[1].value").value(true))
                .andExpect(jsonPath("$.trace[2].tMs").value(50))
                .andExpect(jsonPath("$.trace[2].kind").value("INPUT"))
                .andExpect(jsonPath("$.trace[2].value").value(false))
                .andExpect(jsonPath("$.trace[3].tMs").value(50))
                .andExpect(jsonPath("$.trace[3].kind").value("OUTPUT"))
                .andExpect(jsonPath("$.trace[3].value").value(false));
    }

    @Test
    void closedLoopExampleReturnsPlantStatsAndKpis() throws Exception {
        MvcResult fetched = mockMvc.perform(get("/api/v1/plc/examples/closed-loop-cylinder-sort"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plant.seed").value(42))
                .andExpect(jsonPath("$.plant.devices", hasSize(2)))
                .andExpect(jsonPath("$.plant.devices[0].kind").value("CYLINDER"))
                .andExpect(jsonPath("$.plant.devices[1].kind").value("VISION_STATION"))
                .andReturn();
        MvcResult run = mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(fetched.getResponse().getContentAsByteArray()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outputs['Q0.0']").value(false))
                .andExpect(jsonPath("$.inputs['I0.1']").value(true))
                .andExpect(jsonPath("$.inputs['I0.2']").value(false))
                .andExpect(jsonPath("$.plantStats", hasSize(2)))
                .andExpect(jsonPath("$.plantStats[0].deviceId").value("cyl1"))
                .andExpect(jsonPath("$.plantStats[0].kind").value("CYLINDER"))
                .andExpect(jsonPath("$.plantStats[0].state").value("RETRACTED"))
                .andExpect(jsonPath("$.plantStats[0].extendCount").value(1))
                .andExpect(jsonPath("$.plantStats[0].retractCount").value(1))
                .andExpect(jsonPath("$.plantStats[0].movingMs").value(400))
                .andExpect(jsonPath("$.plantStats[0].stalledMs").value(0))
                .andExpect(jsonPath("$.plantStats[0].inspections").doesNotExist())
                .andExpect(jsonPath("$.plantStats[1].deviceId").value("cam1"))
                .andExpect(jsonPath("$.plantStats[1].kind").value("VISION_STATION"))
                .andExpect(jsonPath("$.plantStats[1].state").value("IDLE"))
                .andExpect(jsonPath("$.plantStats[1].inspections").value(1))
                .andExpect(jsonPath("$.plantStats[1].passCount").value(1))
                .andExpect(jsonPath("$.plantStats[1].ngCount").value(0))
                .andExpect(jsonPath("$.plantStats[1].yieldRate").value(1.0))
                .andExpect(jsonPath("$.plantStats[1].busyMs").value(200))
                .andExpect(jsonPath("$.plantStats[1].extendCount").doesNotExist())
                .andExpect(jsonPath("$.kpis.cylindersExtended").value(1))
                .andExpect(jsonPath("$.kpis.cylindersRetracted").value(1))
                .andExpect(jsonPath("$.kpis.cylinderMovingMs").value(400))
                .andExpect(jsonPath("$.kpis.cylinderStalledMs").value(0))
                .andExpect(jsonPath("$.kpis.inspections").value(1))
                .andExpect(jsonPath("$.kpis.passed").value(1))
                .andExpect(jsonPath("$.kpis.rejected").value(0))
                .andExpect(jsonPath("$.kpis.yieldRate").value(1.0))
                .andExpect(jsonPath("$.kpis.visionBusyMs").value(200))
                .andExpect(jsonPath("$.kpis.partsDetected").value(0))
                .andExpect(jsonPath("$.kpis.conveyorRunningMs").value(0))
                .andReturn();

        JsonNode tree = objectMapper.readTree(run.getResponse().getContentAsByteArray());
        java.util.List<String> plantStates = new java.util.ArrayList<>();
        for (JsonNode entry : tree.withArray("trace")) {
            if ("PLANT".equals(entry.get("kind").asText())) {
                plantStates.add(entry.get("tMs").asLong() + ":" + entry.get("address").asText() + ":"
                        + entry.get("value").asText());
            }
        }
        assertEquals(java.util.List.of(
                "0:cyl1:RETRACTED",
                "0:cam1:IDLE",
                "110:cyl1:EXTENDING",
                "300:cyl1:EXTENDED",
                "310:cam1:BUSY",
                "510:cam1:PASS",
                "520:cyl1:RETRACTING",
                "520:cam1:IDLE",
                "710:cyl1:RETRACTED"), plantStates);
    }

    @Test
    void invalidScenarioReturns400WithDetails() throws Exception {
        String scenario = """
                {
                  "schemaVersion": "1.0",
                  "name": "broken",
                  "durationMs": 100,
                  "program": { "id": "p", "rungs": [
                    { "id": "r1", "conditions": [ { "address": "Q0.9" } ],
                      "output": { "kind": "COIL", "address": "Q0.0" } } ] }
                }
                """;
        mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(scenario))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PLC_SCENARIO"))
                .andExpect(jsonPath("$.message").value("PLC scenario validation failed."))
                .andExpect(jsonPath("$.details", hasSize(1)))
                .andExpect(jsonPath("$.details[0]", containsString("program.rungs[0].conditions[0].address")));
    }

    @Test
    void unknownPropertiesAndMalformedJsonAreRejected() throws Exception {
        String extraField = """
                {
                  "schemaVersion": "1.0", "name": "extra", "durationMs": 100, "bogus": true,
                  "program": { "id": "p", "rungs": [
                    { "id": "r1", "conditions": [ { "address": "I0.0" } ],
                      "output": { "kind": "COIL", "address": "Q0.0" } } ] }
                }
                """;
        mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(extraField))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message", containsString("Unknown property 'bogus'")));

        mockMvc.perform(post("/api/v1/plc/scenarios/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
    }

    @Test
    void unknownExampleReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/plc/examples/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("PLC_EXAMPLE_NOT_FOUND"))
                .andExpect(jsonPath("$.message", containsString("does-not-exist")));
    }

    @Test
    void examplesEndpointDoesNotExposeMutableState() throws Exception {
        MvcResult first = mockMvc.perform(get("/api/v1/plc/examples"))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult second = mockMvc.perform(get("/api/v1/plc/examples"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode tree = objectMapper.readTree(first.getResponse().getContentAsByteArray());
        assertTrue(tree.isArray());
        assertFalse(tree.isEmpty());
        assertEquals(tree, objectMapper.readTree(second.getResponse().getContentAsByteArray()));
    }
}
