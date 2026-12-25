package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.support.ScenarioTestFiles;
import com.virtualpath.sim.validation.ValidationResult;

@SpringBootTest
@AutoConfigureMockMvc
class ScenarioControllerTest {

    private static final Path STORAGE_DIR = createStorageDir();

    private static final Pattern VIOLATION_CODE = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final Set<String> RESULT_FIELDS = Set.of("schemaVersion", "scenarioId", "valid", "violations", "summary");
    private static final Set<String> VIOLATION_FIELDS = Set.of("code", "severity", "entityIds", "message", "fixHint");
    private static final Set<String> SUMMARY_FIELDS = Set.of("errors", "warnings", "infos");
    private static final Set<String> SEVERITIES = Set.of("error", "warning", "info");

    @DynamicPropertySource
    static void scenarioStorageProperties(DynamicPropertyRegistry registry) {
        registry.add("sim.storage.scenario-dir", () -> STORAGE_DIR.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private static Path createStorageDir() {
        try {
            return Files.createTempDirectory("vpsim-scenario-it-");
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot create temporary scenario storage directory", ex);
        }
    }

    @AfterAll
    static void deleteStorageDir() throws IOException {
        if (Files.exists(STORAGE_DIR)) {
            try (Stream<Path> paths = Files.walk(STORAGE_DIR)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions postScenario(ObjectNode payload) throws Exception {
        return mockMvc.perform(post("/api/v1/scenarios")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()));
    }

    private ResultActions validateDraft(ObjectNode payload) throws Exception {
        return mockMvc.perform(post("/api/v1/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()));
    }

    private JsonNode body(MvcResult result) throws IOException {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private JsonNode getStored(String scenarioId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", scenarioId))
                .andExpect(status().isOk())
                .andReturn();
        return body(result);
    }

    private void storeScenario(ObjectNode payload) throws Exception {
        postScenario(payload).andExpect(status().isCreated());
    }

    private static JsonNode findByScenarioId(JsonNode array, String scenarioId) {
        for (JsonNode item : array) {
            if (scenarioId.equals(item.path("scenarioId").asText())) {
                return item;
            }
        }
        return null;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    // ------------------------------------------------------------------ POST /scenarios

    @Test
    void postScenarioStoresDocumentAndReturnsLocation() throws Exception {
        String id = "scn_it_post_ok";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);

        MvcResult result = postScenario(payload)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/v1/scenarios/" + id)))
                .andExpect(jsonPath("$.scenarioId").value(id))
                .andExpect(jsonPath("$.orders.length()").value(2))
                .andExpect(jsonPath("$.zones[0].lines[0].stations.length()").value(4))
                .andReturn();

        JsonNode posted = body(result);
        assertEquals("检测线 A 方案", posted.get("name").asText());

        Path file = STORAGE_DIR.resolve(id + ".json");
        assertTrue(Files.isRegularFile(file), "scenario must be persisted to " + file);
        Scenario stored = ScenarioTestFiles.mapper().readValue(file.toFile(), Scenario.class);
        assertEquals(id, stored.scenarioId());
        assertEquals("检测线 A 方案", stored.name());

        JsonNode fetched = getStored(id);
        assertEquals(posted, fetched);
        assertEquals("triangular", fetched.at("/zones/0/lines/0/stations/1/process/cycleTime/dist").asText());
        assertEquals("mm", fetched.at("/units/length").asText());
        assertEquals("2026-12-25T00:00:00Z", fetched.at("/metadata/createdAt").asText());
    }

    @Test
    void postDuplicateScenarioReturnsConflict() throws Exception {
        String id = "scn_it_duplicate";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        storeScenario(payload);

        ObjectNode conflicting = payload.deepCopy();
        conflicting.put("name", "Should not overwrite");
        postScenario(conflicting)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SCENARIO_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.message").value("Scenario 'scn_it_duplicate' already exists."));

        assertEquals("检测线 A 方案", getStored(id).get("name").asText());
    }

    @Test
    void postUnknownTopLevelPropertyReturnsBadRequest() throws Exception {
        String id = "scn_it_unknown_prop";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        payload.put("unexpectedField", true);

        postScenario(payload)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Unknown property 'unexpectedField'."))
                .andExpect(jsonPath("$.details").doesNotExist());

        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", id)).andExpect(status().isNotFound());
        assertFalse(Files.exists(STORAGE_DIR.resolve(id + ".json")));
    }

    @Test
    void postUnknownNestedPropertyReturnsBadRequestWithPath() throws Exception {
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-machining.json", "scn_it_unknown_nested");
        ScenarioTestFiles.station(payload, "st_20").put("extra", 1);

        postScenario(payload)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value(containsString("Unknown property 'extra'")))
                .andExpect(jsonPath("$.message").value(containsString("zones[0].lines[0].stations[1]")));
    }

    @Test
    void postUnknownDistributionTypeReturnsBadRequest() throws Exception {
        String id = "scn_it_bad_dist";
        ObjectNode unknownType = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(unknownType, "st_10"),
                "{'dist':'weibull','scale':2,'shape':1}");

        postScenario(unknownType)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value(containsString("weibull")));

        ObjectNode missingType = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(missingType, "st_10"), "{'value':8}");

        postScenario(missingType)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));

        ObjectNode extraField = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(extraField, "st_10"),
                "{'dist':'constant','value':8,'mode':2}");

        postScenario(extraField)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Unknown property 'mode' at 'zones[0].lines[0].stations[0].process.cycleTime'."));

        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", id)).andExpect(status().isNotFound());
    }

    @Test
    void postConstraintViolationsReturnBadRequestWithDetails() throws Exception {
        String id = "scn_it_constraints";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "bad id!");
        ObjectNode st10 = ScenarioTestFiles.station(payload, "st_10");
        ObjectNode footprint = st10.putObject("footprint");
        footprint.putArray("size").add(3000).add(-900);
        ((ObjectNode) payload.get("simulation")).putArray("seeds");
        ((ObjectNode) payload.get("units")).put("upAxis", "Z");

        MvcResult result = postScenario(payload)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.details", hasSize(4)))
                .andReturn();

        List<String> details = new ArrayList<>();
        body(result).get("details").forEach(node -> details.add(node.asText()));
        assertTrue(details.stream().anyMatch(d -> d.startsWith("scenarioId: ")), () -> "details: " + details);
        assertTrue(details.stream().anyMatch(d -> d.startsWith("units.upAxis: ")), () -> "details: " + details);
        assertTrue(details.stream().anyMatch(d -> d.startsWith("zones[0].lines[0].stations[0].footprint.size[1]: ")),
                () -> "details: " + details);
        assertTrue(details.stream().anyMatch(d -> d.startsWith("simulation.seeds: ")), () -> "details: " + details);
        assertEquals(details.stream().sorted().toList(), details, "details must be sorted");

        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", id)).andExpect(status().isNotFound());
    }

    @Test
    void postMissingRequiredFieldsReturnBadRequest() throws Exception {
        String absentUnitsId = "scn_it_missing_units";
        ObjectNode missingUnits = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", absentUnitsId);
        missingUnits.remove("units");
        postScenario(missingUnits)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("units")));

        String missingOrdersId = "scn_it_missing_orders";
        ObjectNode missingOrders = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", missingOrdersId);
        missingOrders.remove("orders");
        postScenario(missingOrders)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        String missingModelId = "scn_it_missing_model";
        ObjectNode missingModel = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", missingModelId);
        ScenarioTestFiles.station(missingModel, "st_10").remove("modelId");
        postScenario(missingModel)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]")
                        .value(containsString("zones[0].lines[0].stations[0].modelId")));

        String missingDistributionFieldId = "scn_it_missing_dist_field";
        ObjectNode missingDistributionField =
                ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", missingDistributionFieldId);
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(missingDistributionField, "st_10"),
                "{'dist':'constant'}");
        postScenario(missingDistributionField)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]")
                        .value(containsString("zones[0].lines[0].stations[0].process.cycleTime.value")));

        String malformedId = "scn_it_malformed_shape";
        ObjectNode badShift = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", malformedId);
        ScenarioTestFiles.shift(badShift, "shift_day").put("end", -5);
        postScenario(badShift)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        for (String id : List.of(absentUnitsId, missingOrdersId, missingModelId, missingDistributionFieldId, malformedId)) {
            assertFalse(Files.exists(STORAGE_DIR.resolve(id + ".json")), id + " must not be stored");
        }
    }

    @Test
    void postNonIntegerQuantityFailsAsMalformedJson() throws Exception {
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_it_float_qty");
        ScenarioTestFiles.order(payload, "wo_001").put("qty", 1.5);

        postScenario(payload)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
    }

    @Test
    void postSemanticallyInvalidScenarioIsStoredForLaterValidation() throws Exception {
        String id = "scn_it_store_invalid_semantics";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        ScenarioTestFiles.aisle(payload, "aisle_1").put("width", 1000);

        postScenario(payload).andExpect(status().isCreated());

        assertEquals(1000, getStored(id).at("/aisles/0/width").asInt());
        mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.violations[0].code").value("AISLE_WIDTH_BELOW_MIN"));
    }

    // ------------------------------------------------------------------ GET /scenarios

    @Test
    void listScenariosReturnsSummariesSortedByScenarioId() throws Exception {
        String machiningId = "scn_it_list_machining";
        String inspectionId = "scn_it_list_inspection";
        storeScenario(ScenarioTestFiles.exampleWithId("scenario-machining.json", machiningId));
        storeScenario(ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", inspectionId));

        MvcResult result = mockMvc.perform(get("/api/v1/scenarios"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andReturn();

        JsonNode list = body(result);
        List<String> ids = new ArrayList<>();
        for (JsonNode item : list) {
            ids.add(item.get("scenarioId").asText());
            assertEquals(Set.of("scenarioId", "name", "zones", "stations", "products", "orders"),
                    new HashSet<>(fieldNames(item)));
        }
        assertEquals(ids.stream().sorted().toList(), ids, "scenarios must be listed in scenarioId order");

        JsonNode machining = findByScenarioId(list, machiningId);
        assertNotNull(machining);
        assertEquals("机加线方案", machining.get("name").asText());
        assertEquals(1, machining.get("zones").asInt());
        assertEquals(4, machining.get("stations").asInt());
        assertEquals(2, machining.get("products").asInt());
        assertEquals(3, machining.get("orders").asInt());

        JsonNode inspection = findByScenarioId(list, inspectionId);
        assertNotNull(inspection);
        assertEquals("检测线 A 方案", inspection.get("name").asText());
        assertEquals(1, inspection.get("zones").asInt());
        assertEquals(4, inspection.get("stations").asInt());
        assertEquals(1, inspection.get("products").asInt());
        assertEquals(2, inspection.get("orders").asInt());
    }

    @Test
    void getUnknownScenarioReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", "scn_it_does_not_exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Scenario 'scn_it_does_not_exist' was not found."));
    }

    // ------------------------------------------------------------------ PUT /scenarios/{id}

    @Test
    void putReplacesExistingScenario() throws Exception {
        String id = "scn_it_put_ok";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        storeScenario(payload);

        ObjectNode replacement = payload.deepCopy();
        replacement.put("name", "Renamed inspection line");
        ((ObjectNode) replacement.get("simulation")).put("warmup", 60);
        ScenarioTestFiles.order(replacement, "wo_001").put("qty", 99);

        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(replacement.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scenarioId").value(id))
                .andExpect(jsonPath("$.simulation.warmup").value(60))
                .andExpect(jsonPath("$.orders[0].qty").value(99));

        JsonNode fetched = getStored(id);
        assertEquals("Renamed inspection line", fetched.get("name").asText());
        assertEquals(60, fetched.at("/simulation/warmup").asInt());
        assertEquals(99, fetched.at("/orders/0/qty").asInt());

        Scenario fromDisk = ScenarioTestFiles.mapper().readValue(STORAGE_DIR.resolve(id + ".json").toFile(), Scenario.class);
        assertEquals("Renamed inspection line", fromDisk.name());
        assertEquals(60.0, fromDisk.simulation().warmup(), 0.0);
    }

    @Test
    void putUnknownScenarioReturnsNotFound() throws Exception {
        String id = "scn_it_put_missing";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);

        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Scenario 'scn_it_put_missing' was not found."));

        assertFalse(Files.exists(STORAGE_DIR.resolve(id + ".json")));
    }

    @Test
    void putMismatchedScenarioIdReturnsBadRequest() throws Exception {
        String id = "scn_it_put_mismatch";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        storeScenario(payload);

        ObjectNode other = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_it_other");
        other.put("name", "Body with other id");

        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(other.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("SCENARIO_ID_MISMATCH"))
                .andExpect(jsonPath("$.message").value(containsString("scn_it_put_mismatch")))
                .andExpect(jsonPath("$.message").value(containsString("scn_it_other")));

        assertEquals("检测线 A 方案", getStored(id).get("name").asText());
    }

    @Test
    void putInvalidPayloadReturnsBadRequestAndKeepsStoredScenario() throws Exception {
        String id = "scn_it_put_invalid";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        storeScenario(payload);

        ObjectNode invalid = payload.deepCopy();
        invalid.remove("zones");

        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalid.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        ObjectNode unknownProperty = payload.deepCopy();
        unknownProperty.put("surprise", 1);
        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownProperty.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));

        assertEquals("检测线 A 方案", getStored(id).get("name").asText());
    }

    // ------------------------------------------------------------------ POST /scenarios/{id}/validate

    @Test
    void validateStoredScenarioReturnsContractResult() throws Exception {
        String id = "scn_it_validate_valid";
        storeScenario(ScenarioTestFiles.exampleWithId("scenario-machining.json", id));

        MvcResult result = mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.scenarioId").value(id))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.violations", hasSize(0)))
                .andExpect(jsonPath("$.summary.errors").value(0))
                .andExpect(jsonPath("$.summary.warnings").value(0))
                .andExpect(jsonPath("$.summary.infos").value(0))
                .andReturn();

        assertValidationResultMatchesContract(body(result));
    }

    @Test
    void validateStoredScenarioReportsRuleViolations() throws Exception {
        String id = "scn_it_validate_invalid";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", id);
        ScenarioTestFiles.aisle(payload, "aisle_1").put("width", 1200);
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(payload, "st_20"), 3000, 0, 5000);
        storeScenario(payload);

        MvcResult result = mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.scenarioId").value(id))
                .andExpect(jsonPath("$.violations", hasSize(2)))
                .andExpect(jsonPath("$.violations[0].code").value("AISLE_WIDTH_BELOW_MIN"))
                .andExpect(jsonPath("$.violations[0].severity").value("error"))
                .andExpect(jsonPath("$.violations[0].entityIds[0]").value("aisle_1"))
                .andExpect(jsonPath("$.violations[0].message").value(containsString("1200 mm")))
                .andExpect(jsonPath("$.violations[1].code").value("LAYOUT_FOOTPRINT_OVERLAP"))
                .andExpect(jsonPath("$.violations[1].entityIds[0]").value("st_10"))
                .andExpect(jsonPath("$.violations[1].entityIds[1]").value("st_20"))
                .andExpect(jsonPath("$.summary.errors").value(2))
                .andExpect(jsonPath("$.summary.warnings").value(0))
                .andExpect(jsonPath("$.summary.infos").value(0))
                .andReturn();

        JsonNode node = body(result);
        assertValidationResultMatchesContract(node);

        // Validating never mutates the stored scenario.
        assertEquals(1200, getStored(id).at("/aisles/0/width").asInt());
    }

    @Test
    void validateUnknownStoredScenarioReturnsNotFound() throws Exception {
        mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", "scn_it_missing_validate"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Scenario 'scn_it_missing_validate' was not found."));
    }

    // ------------------------------------------------------------------ POST /validate (draft)

    @Test
    void validateDraftDoesNotStoreScenario() throws Exception {
        String id = "scn_it_draft_valid";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", id);

        mockMvc.perform(post("/api/v1/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.scenarioId").value(id))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.violations", hasSize(0)))
                .andExpect(jsonPath("$.summary.errors").value(0));

        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", id)).andExpect(status().isNotFound());
        assertFalse(Files.exists(STORAGE_DIR.resolve(id + ".json")));
    }

    @Test
    void validateDraftReportsViolationsWithoutStoring() throws Exception {
        String id = "scn_it_draft_invalid";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", id);
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(payload, "st_10"),
                "{'dist':'triangular','min':5,'mode':12,'max':9}");

        MvcResult result = validateDraft(payload)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.violations", hasSize(1)))
                .andExpect(jsonPath("$.violations[0].code").value("DISTRIBUTION_INVALID"))
                .andExpect(jsonPath("$.violations[0].entityIds[0]").value("st_10"))
                .andExpect(jsonPath("$.summary.errors").value(1))
                .andReturn();

        assertValidationResultMatchesContract(body(result));
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", id)).andExpect(status().isNotFound());
        assertFalse(Files.exists(STORAGE_DIR.resolve(id + ".json")));
    }

    @Test
    void validateDraftRejectsSchemaViolations() throws Exception {
        ObjectNode badId = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", "not_a_scenario_id");
        validateDraft(badId)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        ObjectNode unknownProperty = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", "scn_it_draft_unknown");
        unknownProperty.put("extra", true);
        validateDraft(unknownProperty)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Unknown property 'extra'."));
    }

    // ------------------------------------------------------------------ validation result contract shape

    @Test
    void validationResultsConformToContractSchemaShape() throws Exception {
        String validId = "scn_it_shape_valid";
        storeScenario(ScenarioTestFiles.exampleWithId("scenario-machining.json", validId));

        String invalidId = "scn_it_shape_invalid";
        ObjectNode invalid = ScenarioTestFiles.exampleWithId("scenario-machining.json", invalidId);
        ScenarioTestFiles.setPos(ScenarioTestFiles.station(invalid, "st_20"), 3000, 0, 3000);
        ScenarioTestFiles.aisle(invalid, "aisle_1").put("width", 1000);
        ScenarioTestFiles.order(invalid, "wo_201").put("productId", "p_NOPE");
        storeScenario(invalid);

        for (String id : List.of(validId, invalidId)) {
            MvcResult stored = mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", id))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode storedResult = body(stored);
            assertValidationResultMatchesContract(storedResult);
            assertEquals(id, storedResult.get("scenarioId").asText());

            ObjectNode draft = ScenarioTestFiles.example(id.equals(validId) ? "scenario-inspection-line.json" : "scenario-machining.json")
                    .deepCopy();
            draft.put("scenarioId", "scn_it_shape_draft_" + (id.equals(validId) ? "valid" : "invalid"));
            if (id.equals(invalidId)) {
                ScenarioTestFiles.setPos(ScenarioTestFiles.station(draft, "st_20"), 3000, 0, 3000);
                ScenarioTestFiles.aisle(draft, "aisle_1").put("width", 1000);
                ScenarioTestFiles.order(draft, "wo_201").put("productId", "p_NOPE");
            }
            MvcResult draftResponse = validateDraft(draft).andExpect(status().isOk()).andReturn();
            JsonNode draftResult = body(draftResponse);
            assertValidationResultMatchesContract(draftResult);
            assertEquals(draft.get("scenarioId").asText(), draftResult.get("scenarioId").asText());
        }

        MvcResult invalidStored = mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/validate", invalidId))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode badResult = body(invalidStored);
        assertEquals(3, badResult.get("violations").size());
        assertEquals(List.of("AISLE_WIDTH_BELOW_MIN", "LAYOUT_FOOTPRINT_OVERLAP", "ORDER_UNKNOWN_PRODUCT"),
                List.of(badResult.get("violations").get(0).get("code").asText(),
                        badResult.get("violations").get(1).get("code").asText(),
                        badResult.get("violations").get(2).get("code").asText()));
    }

    // ------------------------------------------------------------------ error handling

    @Test
    void malformedJsonAndMissingBodyReturnBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/scenarios")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ not valid json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value(containsString("Malformed request body")));

        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Request body is missing or is not valid JSON."));
    }

    @Test
    void errorBodyIsUniformForUnsupportedMethodUnknownPathAndMediaType() throws Exception {
        mockMvc.perform(delete("/api/v1/scenarios/scn_any"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        mockMvc.perform(get("/api/v1/not-an-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("No endpoint found for this request."));

        mockMvc.perform(post("/api/v1/scenarios")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    /**
     * Structural assertions against validation-result.v1.schema.json without a JSON Schema library:
     * required fields, allowed fields only, code pattern, severity enum, unique entity ids, message
     * limits and summary/valid consistency.
     */
    private void assertValidationResultMatchesContract(JsonNode result) throws Exception {
        assertTrue(result.isObject(), "result must be a JSON object");
        Set<String> fields = new HashSet<>(fieldNames(result));
        assertTrue(RESULT_FIELDS.containsAll(fields), "unexpected result fields: " + fields);
        for (String required : List.of("schemaVersion", "valid", "violations")) {
            assertTrue(result.has(required), "missing required field " + required);
        }
        assertEquals("1.0", result.get("schemaVersion").asText());
        assertTrue(result.get("valid").isBoolean(), "valid must be a boolean");
        assertTrue(result.get("scenarioId").isTextual(), "scenarioId must be a string");
        String scenarioId = result.get("scenarioId").asText();
        assertFalse(scenarioId.isEmpty());
        assertTrue(scenarioId.length() <= 128);

        JsonNode violations = result.get("violations");
        assertTrue(violations.isArray(), "violations must be an array");
        int errors = 0;
        int warnings = 0;
        int infos = 0;
        for (JsonNode violation : violations) {
            assertTrue(violation.isObject());
            Set<String> violationFields = new HashSet<>(fieldNames(violation));
            assertTrue(VIOLATION_FIELDS.containsAll(violationFields), "unexpected violation fields: " + violationFields);
            assertTrue(violation.hasNonNull("code"));
            assertTrue(violation.hasNonNull("severity"));
            assertTrue(violation.hasNonNull("message"));

            String code = violation.get("code").asText();
            assertTrue(VIOLATION_CODE.matcher(code).matches(), "bad violation code: " + code);
            assertTrue(code.length() <= 64);

            String severity = violation.get("severity").asText();
            assertTrue(SEVERITIES.contains(severity), "bad severity: " + severity);

            String message = violation.get("message").asText();
            assertFalse(message.isBlank());
            assertTrue(message.length() <= 1000);

            if (violation.has("entityIds")) {
                assertTrue(violation.get("entityIds").isArray(), "entityIds must be an array");
                Set<String> seen = new HashSet<>();
                for (JsonNode idNode : violation.get("entityIds")) {
                    assertTrue(idNode.isTextual(), "entityIds items must be strings");
                    String entityId = idNode.asText();
                    assertFalse(entityId.isEmpty());
                    assertTrue(entityId.length() <= 128);
                    assertTrue(seen.add(entityId), "duplicate entityId in " + violation);
                }
            }
            if (violation.has("fixHint")) {
                assertTrue(violation.get("fixHint").isTextual(), "fixHint must be a string");
                assertFalse(violation.get("fixHint").asText().isBlank());
                assertTrue(violation.get("fixHint").asText().length() <= 1000);
            }

            switch (severity) {
                case "error" -> errors++;
                case "warning" -> warnings++;
                case "info" -> infos++;
                default -> fail("unreachable severity " + severity);
            }
            if (result.get("valid").asBoolean()) {
                assertFalse("error".equals(severity), "valid=true must not carry error violations");
            }
        }

        boolean valid = result.get("valid").asBoolean();
        assertEquals(errors == 0, valid, "valid must be true exactly when there are no error violations");

        assertTrue(result.has("summary"), "summary is expected on every result");
        JsonNode summary = result.get("summary");
        assertEquals(SUMMARY_FIELDS, new HashSet<>(fieldNames(summary)));
        assertEquals(errors, summary.get("errors").asInt());
        assertEquals(warnings, summary.get("warnings").asInt());
        assertEquals(infos, summary.get("infos").asInt());

        // The JSON must deserialize into the Java result record with the strict mapper as well.
        ValidationResult parsed = ScenarioTestFiles.mapper().treeToValue(result, ValidationResult.class);
        assertEquals(valid, parsed.valid());
        assertEquals(scenarioId, parsed.scenarioId());
        assertEquals(violations.size(), parsed.violations().size());
        assertEquals(errors, parsed.summary().errors());

        if (valid) {
            assertEquals(0, errors, "valid results carry no error violations");
        }
    }
}
