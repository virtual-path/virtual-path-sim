package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * OpenAPI documentation contract for the MES gateway aggregation: {@code /v3/api-docs} lists
 * every {@code /api/v1} endpoint with the expected info block, and Swagger UI plus actuator
 * health stay reachable.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiDocsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private JsonNode apiDocs() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    @Test
    void apiDocsListAllApiPathsWithTitleAndVersion() throws Exception {
        JsonNode doc = apiDocs();
        assertTrue(doc.hasNonNull("openapi"), "missing openapi version field");
        assertEquals("virtual-path-sim", doc.at("/info/title").asText());
        assertEquals("0.1.0", doc.at("/info/version").asText());

        JsonNode paths = doc.get("paths");
        assertNotNull(paths, "missing paths object");
        // path -> HTTP methods that must be documented
        Map<String, Set<String>> expected = new HashMap<>();
        expected.put("/api/v1/scenarios", Set.of("get", "post"));
        expected.put("/api/v1/scenarios/{scenarioId}", Set.of("get", "put"));
        expected.put("/api/v1/scenarios/{scenarioId}/validate", Set.of("post"));
        expected.put("/api/v1/validate", Set.of("post"));
        expected.put("/api/v1/sim-runs", Set.of("get", "post"));
        expected.put("/api/v1/sim-runs/{runId}", Set.of("get"));
        expected.put("/api/v1/sim-runs/{runId}/events", Set.of("get"));
        expected.put("/api/v1/comparisons", Set.of("post"));
        expected.put("/api/v1/scenarios/{scenarioId}/snapshots", Set.of("get", "post"));
        expected.put("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}", Set.of("get"));
        expected.put("/api/v1/plc/scenarios/run", Set.of("post"));
        expected.put("/api/v1/plc/examples", Set.of("get"));
        expected.put("/api/v1/plc/examples/{exampleId}", Set.of("get"));
        expected.put("/api/v1/health", Set.of("get"));
        expected.put("/api/v1/meta", Set.of("get"));

        for (Map.Entry<String, Set<String>> entry : expected.entrySet()) {
            JsonNode pathItem = paths.get(entry.getKey());
            assertNotNull(pathItem, "Missing OpenAPI path " + entry.getKey() + "; got " + paths.fieldNames());
            for (String method : entry.getValue()) {
                assertTrue(pathItem.has(method),
                        "Missing method " + method.toUpperCase() + " on " + entry.getKey());
                assertTrue(pathItem.get(method).path("responses").size() > 0,
                        "No responses documented for " + method.toUpperCase() + " " + entry.getKey());
            }
        }
    }

    @Test
    void apiDocsDocumentEventFilterParametersAndAsyncFlag() throws Exception {
        JsonNode doc = apiDocs();

        JsonNode eventParams = doc.at("/paths/~1api~1v1~1sim-runs~1{runId}~1events/get/parameters");
        Map<String, String> eventParamLocations = new HashMap<>();
        eventParams.forEach(param -> eventParamLocations.put(param.get("name").asText(), param.get("in").asText()));
        assertEquals("path", eventParamLocations.get("runId"));
        assertEquals("query", eventParamLocations.get("seed"));
        assertEquals("query", eventParamLocations.get("from"));
        assertEquals("query", eventParamLocations.get("to"));
        assertEquals("query", eventParamLocations.get("stationId"));
        assertEquals("query", eventParamLocations.get("entityType"));
        assertEquals("query", eventParamLocations.get("types"));
        assertEquals("query", eventParamLocations.get("limit"));
        assertEquals(Set.of("runId", "seed", "from", "to", "stationId", "entityType", "types", "limit"),
                eventParamLocations.keySet());

        // POST /sim-runs exposes the optional async query parameter and body field
        JsonNode createParams = doc.at("/paths/~1api~1v1~1sim-runs/post/parameters");
        Set<String> createParamNames = new HashSet<>();
        createParams.forEach(param -> {
            if ("query".equals(param.get("in").asText())) {
                createParamNames.add(param.get("name").asText());
            }
        });
        assertTrue(createParamNames.contains("async"), "async query parameter not documented: " + createParamNames);

        // SimRunRequest schema includes the async flag and still carries scenarioId
        JsonNode schema = doc.at("/components/schemas/SimRunRequest");
        assertTrue(schema.path("properties").has("scenarioId"), "SimRunRequest.scenarioId missing from schema");
        assertTrue(schema.path("properties").has("async"), "SimRunRequest.async missing from schema");
        JsonNode eventSchema = doc.at("/components/schemas/SimRunRecord");
        assertTrue(eventSchema.path("properties").has("status"));
        assertTrue(eventSchema.path("properties").has("error"));
    }

    @Test
    void apiDocsDocumentPlcScenarioSimulatorSchemas() throws Exception {
        JsonNode doc = apiDocs();
        JsonNode scenario = doc.at("/components/schemas/PlcScenario");
        assertTrue(scenario.path("properties").has("program"), "PlcScenario.program missing from schema");
        assertTrue(scenario.path("properties").has("events"), "PlcScenario.events missing from schema");
        assertTrue(scenario.path("properties").has("scanCycleMs"), "PlcScenario.scanCycleMs missing from schema");
        assertTrue(scenario.path("properties").has("plant"), "PlcScenario.plant missing from schema");
        JsonNode device = doc.at("/components/schemas/PlcDevice");
        for (String field : List.of("id", "kind", "extendOutput", "triggerOutput", "runOutput")) {
            assertTrue(device.path("properties").has(field), "PlcDevice." + field + " missing from schema");
        }
        JsonNode plantStats = doc.at("/components/schemas/PlcPlantStats");
        for (String field : List.of("deviceId", "kind", "state", "inspections", "partsDetected")) {
            assertTrue(plantStats.path("properties").has(field),
                    "PlcPlantStats." + field + " missing from schema");
        }
        JsonNode result = doc.at("/components/schemas/PlcRunResult");
        for (String field : List.of("outputs", "memoryBits", "dataBlocks", "timers", "counters", "outputStats",
                "trace")) {
            assertTrue(result.path("properties").has(field), "PlcRunResult." + field + " missing from schema");
        }
        JsonNode example = doc.at("/components/schemas/PlcExampleSummary");
        for (String field : List.of("id", "name", "durationMs", "scanCycleMs", "rungCount", "eventCount")) {
            assertTrue(example.path("properties").has(field), "PlcExampleSummary." + field + " missing from schema");
        }
    }

    @Test
    void swaggerUiAndActuatorHealthRemainReachable() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("swagger-ui/index.html")));
        mockMvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"));
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
