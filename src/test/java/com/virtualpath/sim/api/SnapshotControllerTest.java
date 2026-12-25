package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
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
import com.virtualpath.sim.support.ScenarioTestFiles;

/**
 * End-to-end API tests for {@code /api/v1/scenarios/{scenarioId}/snapshots}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SnapshotControllerTest {

    private static final Path ROOT = createTempDir();
    private static final Path SCENARIO_DIR = ROOT.resolve("scenarios");
    private static final Path RUN_DIR = ROOT.resolve("runs");
    private static final Path SNAPSHOT_DIR = ROOT.resolve("snapshots");

    private static final Pattern SNAPSHOT_ID = Pattern.compile("^snp_[0-9a-f]{16}$");
    private static final Pattern TIMESTAMP = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry registry) {
        registry.add("sim.storage.scenario-dir", () -> SCENARIO_DIR.toString());
        registry.add("sim.storage.run-dir", () -> RUN_DIR.toString());
        registry.add("sim.storage.snapshot-dir", () -> SNAPSHOT_DIR.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("vpsim-snapshot-api-it-");
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot create temporary test directory", ex);
        }
    }

    @AfterAll
    static void deleteStorage() throws IOException {
        if (Files.exists(ROOT)) {
            try (Stream<Path> paths = Files.walk(ROOT)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode body(MvcResult result) throws IOException {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private void storeScenario(ObjectNode payload) throws Exception {
        mockMvc.perform(post("/api/v1/scenarios")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isCreated());
    }

    private void storeExample(String fileName, String scenarioId) throws Exception {
        storeScenario(ScenarioTestFiles.exampleWithId(fileName, scenarioId));
    }

    private String createRun(String scenarioId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[1],\"detail\":\"minimal\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return body(result).get("runId").asText();
    }

    private ResultActions postSnapshot(String scenarioId, String json) throws Exception {
        return mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/snapshots", scenarioId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private JsonNode getScenario(String scenarioId) throws Exception {
        return body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}", scenarioId))
                .andExpect(status().isOk()).andReturn());
    }

    private static String sha256Hex(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void createSnapshotStoresImmutableCopyHashAndRunKpiSummaries() throws Exception {
        String scenarioId = "scn_snap_create";
        storeExample("scenario-inspection-line.json", scenarioId);
        String runId = createRun(scenarioId);
        JsonNode run = body(mockMvc.perform(get("/api/v1/sim-runs/{runId}", runId)).andExpect(status().isOk()).andReturn());
        JsonNode scenarioBefore = getScenario(scenarioId);

        MvcResult result = postSnapshot(scenarioId,
                "{\"label\":\"baseline v1\",\"note\":\"first snapshot\",\"runIds\":[\"" + runId + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scenarioId").value(scenarioId))
                .andExpect(jsonPath("$.label").value("baseline v1"))
                .andExpect(jsonPath("$.note").value("first snapshot"))
                .andReturn();
        JsonNode snapshot = body(result);
        String snapshotId = snapshot.get("snapshotId").asText();
        assertTrue(SNAPSHOT_ID.matcher(snapshotId).matches(), snapshotId);
        assertTrue(result.getResponse().getHeader("Location").endsWith("/api/v1/scenarios/" + scenarioId
                + "/snapshots/" + snapshotId), result.getResponse().getHeader("Location"));
        assertTrue(TIMESTAMP.matcher(snapshot.get("createdAt").asText()).matches(), snapshot.get("createdAt").asText());

        // content hash = SHA-256 of the compact JSON serialization of the scenario document
        String compactScenario = objectMapper.writeValueAsString(scenarioBefore);
        String expectedHash = sha256Hex(compactScenario);
        assertTrue(SHA256.matcher(snapshot.get("contentHash").asText()).matches());
        assertEquals(expectedHash, snapshot.get("contentHash").asText());
        assertEquals(scenarioBefore, snapshot.get("scenario"));

        // attached run KPI summary
        assertEquals("[\"" + runId + "\"]", snapshot.get("runIds").toString());
        assertEquals(1, snapshot.get("runKpis").size());
        JsonNode runKpi = snapshot.get("runKpis").get(0);
        assertEquals(runId, runKpi.get("runId").asText());
        assertEquals(scenarioId, runKpi.get("scenarioId").asText());
        assertEquals("[1]", runKpi.get("seeds").toString());
        assertEquals(run.get("aggregate"), runKpi.get("aggregate"));

        // stored on disk under <snapshot-dir>/<scenarioId>/<snapshotId>.json
        Path file = SNAPSHOT_DIR.resolve(scenarioId).resolve(snapshotId + ".json");
        assertTrue(Files.isRegularFile(file), file.toString());

        // GET single snapshot returns the identical document
        JsonNode fetched = body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}",
                        scenarioId, snapshotId))
                .andExpect(status().isOk()).andReturn());
        assertEquals(snapshot, fetched);

        // immutability: editing the scenario afterwards leaves the snapshot and its hash untouched
        ObjectNode updated = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", scenarioId);
        updated.put("name", "Changed after snapshot");
        ((ObjectNode) updated.get("simulation")).put("warmup", 0);
        ScenarioTestFiles.order(updated, "wo_001").put("qty", 7);
        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}", scenarioId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updated.toString()))
                .andExpect(status().isOk());

        JsonNode snapshotAfterEdit = body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}",
                        scenarioId, snapshotId))
                .andExpect(status().isOk()).andReturn());
        assertEquals(snapshot, snapshotAfterEdit);
        assertEquals("检测线 A 方案", snapshotAfterEdit.at("/scenario/name").asText());
        assertEquals(1800, snapshotAfterEdit.at("/scenario/simulation/warmup").asInt());
        assertEquals(120, snapshotAfterEdit.at("/scenario/orders/0/qty").asInt());
        assertEquals(expectedHash, snapshotAfterEdit.get("contentHash").asText());
        // the stored file on disk still holds the original document
        JsonNode fromDisk = objectMapper.readTree(file.toFile());
        assertEquals("检测线 A 方案", fromDisk.at("/scenario/name").asText());

        // a new snapshot of the edited scenario has a different hash and reflects the changes
        JsonNode second = body(postSnapshot(scenarioId, "{\"label\":\"after edit\"}")
                .andExpect(status().isCreated()).andReturn());
        assertNotEquals(expectedHash, second.get("contentHash").asText());
        assertEquals("Changed after snapshot", second.at("/scenario/name").asText());
        assertEquals(7, second.at("/scenario/orders/0/qty").asInt());
        assertEquals(sha256Hex(objectMapper.writeValueAsString(getScenario(scenarioId))),
                second.get("contentHash").asText());
        // without runIds the snapshot carries empty runIds / runKpis and no note
        assertEquals("[]", second.get("runIds").toString());
        assertEquals("[]", second.get("runKpis").toString());
        assertFalse(second.has("note"), "note is omitted when not provided");
    }

    @Test
    void listSnapshotsReturnsNewestFirst() throws Exception {
        String scenarioId = "scn_snap_list";
        storeExample("scenario-palletizing.json", scenarioId);
        List<String> createdIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            JsonNode snapshot = body(postSnapshot(scenarioId, "{\"label\":\"v" + (i + 1) + "\"}")
                    .andExpect(status().isCreated()).andReturn());
            createdIds.add(snapshot.get("snapshotId").asText());
            Thread.sleep(5);
        }

        JsonNode list = body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots", scenarioId))
                .andExpect(status().isOk())
                .andReturn());
        assertEquals(3, list.size());
        assertEquals(List.of(createdIds.get(2), createdIds.get(1), createdIds.get(0)),
                List.of(list.get(0).get("snapshotId").asText(), list.get(1).get("snapshotId").asText(),
                        list.get(2).get("snapshotId").asText()));
        // list items are full snapshot records, newest first by createdAt
        assertEquals("v3", list.get(0).get("label").asText());
        assertEquals("v1", list.get(2).get("label").asText());
        assertTrue(list.get(0).get("createdAt").asText().compareTo(list.get(1).get("createdAt").asText()) >= 0);
        assertEquals("码垛单元方案", list.get(0).at("/scenario/name").asText());

        // a different scenario has its own empty snapshot list
        storeExample("scenario-inspection-line.json", "scn_snap_list_empty");
        JsonNode empty = body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots", "scn_snap_list_empty"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, empty.size());
    }

    @Test
    void snapshotLookupsReturn404ForUnknownScenarioRunOrSnapshot() throws Exception {
        String scenarioId = "scn_snap_404";
        storeExample("scenario-inspection-line.json", scenarioId);
        storeExample("scenario-machining.json", "scn_snap_404_other");
        String foreignRun = createRun("scn_snap_404_other");
        String snapshotId = body(postSnapshot(scenarioId, "{\"label\":\"v1\"}").andExpect(status().isCreated()).andReturn())
                .get("snapshotId").asText();

        mockMvc.perform(post("/api/v1/scenarios/{scenarioId}/snapshots", "scn_snap_missing")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"x\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots", "scn_snap_missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}", scenarioId, "snp_ffffffffffffffff"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SNAPSHOT_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Snapshot 'snp_ffffffffffffffff' of scenario '" + scenarioId
                        + "' was not found."));
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}", scenarioId, "not-a-snapshot"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SNAPSHOT_NOT_FOUND"));
        // snapshot exists but under another scenario path
        mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}", "scn_snap_404_other", snapshotId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SNAPSHOT_NOT_FOUND"));
        // unknown run id referenced by the snapshot request
        postSnapshot(scenarioId, "{\"label\":\"x\",\"runIds\":[\"run_ffffffffffffffff\"]}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"));
        // run of a different scenario
        postSnapshot(scenarioId, "{\"label\":\"x\",\"runIds\":[\"" + foreignRun + "\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_SNAPSHOT_REQUEST"))
                .andExpect(jsonPath("$.message").value(containsString("belongs to scenario 'scn_snap_404_other'")));
    }

    @Test
    void snapshotRequestValidationAndDuplicateRunIds() throws Exception {
        String scenarioId = "scn_snap_validation";
        storeExample("scenario-palletizing.json", scenarioId);
        String runId = createRun(scenarioId);

        postSnapshot(scenarioId, "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("label")));
        postSnapshot(scenarioId, "{\"label\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        postSnapshot(scenarioId, "{\"label\":\"x\",\"unknown\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Unknown property 'unknown'."));
        postSnapshot(scenarioId, "{ broken")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));

        // duplicate run ids are de-duplicated in request order
        JsonNode snapshot = body(postSnapshot(scenarioId,
                        "{\"label\":\"dedup\",\"runIds\":[\"" + runId + "\",\"" + runId + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.runIds", hasSize(1)))
                .andExpect(jsonPath("$.runKpis", hasSize(1)))
                .andReturn());
        assertEquals(runId, snapshot.get("runIds").get(0).asText());
    }

    @Test
    void snapshotEndpointsRejectUnsupportedMethodsAndKeepUniformErrors() throws Exception {
        String scenarioId = "scn_snap_methods";
        storeExample("scenario-inspection-line.json", scenarioId);
        String snapshotId = body(postSnapshot(scenarioId, "{\"label\":\"v1\"}").andExpect(status().isCreated()).andReturn())
                .get("snapshotId").asText();

        mockMvc.perform(put("/api/v1/scenarios/{scenarioId}/snapshots/{snapshotId}", scenarioId, snapshotId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"hack\"}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"));
        // snapshot is still unchanged and only one snapshot exists
        JsonNode list = body(mockMvc.perform(get("/api/v1/scenarios/{scenarioId}/snapshots", scenarioId))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, list.size());
        assertEquals("v1", list.get(0).get("label").asText());
    }
}
