package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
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
import com.virtualpath.sim.des.EventLogContractTest;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.run.SimRunRecord;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;
import com.virtualpath.sim.support.TestScenarios;

/**
 * End-to-end API tests for {@code /api/v1/sim-runs}, {@code /api/v1/sim-runs/{id}/events} and
 * {@code /api/v1/comparisons} (MockMvc + temporary scenario/run/snapshot directories).
 */
@SpringBootTest
@AutoConfigureMockMvc
class SimRunControllerTest {

    private static final Path ROOT = createTempDir();
    private static final Path SCENARIO_DIR = ROOT.resolve("scenarios");
    private static final Path RUN_DIR = ROOT.resolve("runs");
    private static final Path SNAPSHOT_DIR = ROOT.resolve("snapshots");

    private static final Pattern RUN_ID = Pattern.compile("^run_[0-9a-f]{16}$");
    private static final Pattern TIMESTAMP = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Set<String> ORDER_DONE_OR_SHIFT = Set.of("order.done", "shift.change");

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
            return Files.createTempDirectory("vpsim-run-api-it-");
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

    private void storeExample(String fileName, String scenarioId) throws Exception {
        ObjectNode payload = ScenarioTestFiles.exampleWithId(fileName, scenarioId);
        mockMvc.perform(post("/api/v1/scenarios")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isCreated());
    }

    private void storeCustom(TestScenarios.ScenarioBuilder builder) throws Exception {
        ObjectNode payload = objectMapper.valueToTree(builder.build());
        mockMvc.perform(post("/api/v1/scenarios")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isCreated());
    }

    private ResultActions postRun(String json) throws Exception {
        return mockMvc.perform(post("/api/v1/sim-runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private JsonNode createRun(String scenarioId) throws Exception {
        MvcResult result = postRun("{\"scenarioId\":\"" + scenarioId + "\"}")
                .andExpect(status().isCreated())
                .andReturn();
        return body(result);
    }

    private ResultActions postComparison(String json) throws Exception {
        return mockMvc.perform(post("/api/v1/comparisons")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private static List<String> nonEmptyLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return lines;
    }

    // ------------------------------------------------------------------ POST /sim-runs

    @Test
    void createRunExecutesConfiguredSeedsAndPersistsEverything() throws Exception {
        String scenarioId = "scn_run_default_seeds";
        storeExample("scenario-inspection-line.json", scenarioId);

        MvcResult result = postRun("{\"scenarioId\":\"" + scenarioId + "\"}")
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode run = body(result);
        String runId = run.get("runId").asText();
        assertTrue(RUN_ID.matcher(runId).matches(), runId);
        assertTrue(result.getResponse().getHeader("Location").endsWith("/api/v1/sim-runs/" + runId),
                result.getResponse().getHeader("Location"));

        assertEquals(scenarioId, run.get("scenarioId").asText());
        assertEquals("COMPLETED", run.get("status").asText());
        assertEquals("standard", run.get("detail").asText());
        assertTrue(TIMESTAMP.matcher(run.get("createdAt").asText()).matches(), run.get("createdAt").asText());
        assertEquals("[1,2,3]", run.get("seeds").toString());
        assertEquals(3, run.get("kpis").size());
        for (int i = 0; i < 3; i++) {
            JsonNode kpi = run.get("kpis").get(i);
            assertEquals(i + 1, kpi.get("seed").asInt());
            assertEquals(scenarioId, kpi.get("scenarioId").asText());
            assertEquals("standard", kpi.get("detail").asText());
            assertEquals(80, kpi.get("throughputUnits").asInt());
            assertEquals(1, kpi.get("ordersCompleted").asInt());
            assertEquals(1, kpi.get("ordersOnTime").asInt());
            assertEquals(4, kpi.get("stations").size());
            assertEquals(4, kpi.get("bottlenecks").size());
            assertEquals(kpi.get("eventCount").asInt(), run.get("eventLogRefs").get(i).get("events").asInt());
            assertEquals(i + 1, run.get("eventLogRefs").get(i).get("seed").asInt());
            assertEquals("events-" + (i + 1) + ".ndjson", run.get("eventLogRefs").get(i).get("file").asText());
            assertEquals("/api/v1/sim-runs/" + runId + "/events?seed=" + (i + 1),
                    run.get("eventLogRefs").get(i).get("href").asText());
        }
        JsonNode aggregate = run.get("aggregate");
        assertEquals(3, aggregate.get("seedCount").asInt());
        assertEquals(80.0, aggregate.get("throughputUnits").asDouble(), 1e-9);
        assertEquals(1.0, aggregate.get("onTimeRate").asDouble(), 1e-9);
        assertEquals(4, aggregate.get("stations").size());

        // persisted layout: <run-dir>/<runId>/run.json + events-<seed>.ndjson
        Path runDir = RUN_DIR.resolve(runId);
        assertTrue(Files.isRegularFile(runDir.resolve("run.json")));
        for (int seed : List.of(1, 2, 3)) {
            Path eventsFile = runDir.resolve("events-" + seed + ".ndjson");
            assertTrue(Files.isRegularFile(eventsFile), eventsFile.toString());
            List<String> lines = Files.readAllLines(eventsFile, StandardCharsets.UTF_8);
            assertEquals(run.get("kpis").get(seed - 1).get("eventCount").asInt(), lines.size());
        }
        // run.json round-trips through the strict mapper
        SimRunRecord fromDisk = ScenarioTestFiles.mapper().readValue(runDir.resolve("run.json").toFile(),
                SimRunRecord.class);
        assertEquals(runId, fromDisk.runId());
        assertEquals(3, fromDisk.seeds().size());
        assertEquals(SimulationDetail.standard, fromDisk.detail());
        assertEquals(run.get("aggregate").get("throughputUnits").asDouble(), fromDisk.aggregate().throughputUnits(), 1e-9);

        // GET /sim-runs/{runId} returns the identical record
        MvcResult fetched = mockMvc.perform(get("/api/v1/sim-runs/{runId}", runId))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(run, body(fetched));
    }

    @Test
    void createRunWithExplicitSeedsAndMinimalDetail() throws Exception {
        String scenarioId = "scn_run_explicit";
        storeExample("scenario-inspection-line.json", scenarioId);

        MvcResult result = postRun("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[5,7],\"detail\":\"minimal\"}")
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode run = body(result);
        String runId = run.get("runId").asText();
        assertEquals("[5,7]", run.get("seeds").toString());
        assertEquals("minimal", run.get("detail").asText());
        assertEquals(2, run.get("kpis").size());
        assertEquals(5, run.get("kpis").get(0).get("seed").asInt());
        assertEquals(7, run.get("kpis").get(1).get("seed").asInt());
        assertEquals("minimal", run.get("kpis").get(0).get("detail").asText());
        assertEquals(2, run.get("eventLogRefs").size());
        assertEquals("events-5.ndjson", run.get("eventLogRefs").get(0).get("file").asText());
        assertEquals("events-7.ndjson", run.get("eventLogRefs").get(1).get("file").asText());
        assertTrue(Files.isRegularFile(RUN_DIR.resolve(runId).resolve("events-5.ndjson")));
        assertTrue(Files.isRegularFile(RUN_DIR.resolve(runId).resolve("events-7.ndjson")));
        assertFalse(Files.exists(RUN_DIR.resolve(runId).resolve("events-1.ndjson")));

        // minimal detail: only order.done, shift.change and machine down transitions
        MvcResult events = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "7"))
                .andExpect(status().isOk())
                .andReturn();
        List<String> lines = nonEmptyLines(events.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(run.get("kpis").get(1).get("eventCount").asInt(), lines.size());
        for (String line : lines) {
            SimEvent event = ScenarioTestFiles.mapper().readValue(line, SimEvent.class);
            if (event.type().equals("machine.state")) {
                assertEquals("down", event.state());
            } else {
                assertTrue(ORDER_DONE_OR_SHIFT.contains(event.type()), line);
            }
        }
    }

    @Test
    void createRunRejectsScenarioWithErrorsButAcceptsWarningOnlyScenarios() throws Exception {
        // capacity error: palletizing with a 2500 s horizon over a 2500 s shift (st_30 needs 2960 s)
        ObjectNode invalid = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", "scn_run_invalid");
        ObjectNode simulation = (ObjectNode) invalid.get("simulation");
        simulation.put("horizon", 2500);
        simulation.put("warmup", 0);
        ObjectNode shift = ScenarioTestFiles.shift(invalid, "shift_day");
        shift.put("end", 2500);
        shift.putArray("breaks");
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(invalid.toString()))
                .andExpect(status().isCreated());

        int runsBefore = body(mockMvc.perform(get("/api/v1/sim-runs")).andExpect(status().isOk()).andReturn()).size();
        MvcResult rejected = postRun("{\"scenarioId\":\"scn_run_invalid\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("SCENARIO_INVALID"))
                .andExpect(jsonPath("$.message").value(containsString("scn_run_invalid")))
                .andExpect(jsonPath("$.message").value(containsString("1 error(s)")))
                .andExpect(jsonPath("$.details", hasSize(1)))
                .andExpect(jsonPath("$.details[0]").value(containsString("CAPACITY_INSUFFICIENT")))
                .andExpect(jsonPath("$.validation.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.validation.scenarioId").value("scn_run_invalid"))
                .andExpect(jsonPath("$.validation.valid").value(false))
                .andExpect(jsonPath("$.validation.summary.errors").value(1))
                .andExpect(jsonPath("$.validation.violations[0].code").value("CAPACITY_INSUFFICIENT"))
                .andExpect(jsonPath("$.validation.violations[0].entityIds[0]").value("st_30"))
                .andReturn();
        JsonNode error = body(rejected);
        assertTrue(error.get("details").get(0).asText().startsWith("CAPACITY_INSUFFICIENT: Station st_30 requires 2960 s"));
        // no run was persisted
        assertEquals(runsBefore, body(mockMvc.perform(get("/api/v1/sim-runs")).andExpect(status().isOk()).andReturn()).size());
        assertTrue(body(mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", "scn_run_invalid"))
                .andExpect(status().isOk()).andReturn()).isEmpty());

        // warnings and infos do not block a run (missing BOM is only a warning)
        ObjectNode warningOnly = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_run_warning");
        ScenarioTestFiles.product(warningOnly, "p_A").remove("bom");
        warningOnly.withArray("products").add(ScenarioTestFiles.json(
                "{ \"id\": \"p_spare\", \"route\": [\"st_10\"], \"bom\": [\"mat_x\"] }"));
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(warningOnly.toString()))
                .andExpect(status().isCreated());
        MvcResult accepted = postRun("{\"scenarioId\":\"scn_run_warning\",\"seeds\":[1],\"detail\":\"minimal\"}")
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode acceptedRun = body(accepted);
        assertEquals("COMPLETED", acceptedRun.get("status").asText());
        assertEquals(80, acceptedRun.get("kpis").get(0).get("throughputUnits").asInt());
    }

    @Test
    void createRunValidatesRequest() throws Exception {
        storeExample("scenario-inspection-line.json", "scn_run_validation");

        // missing scenarioId -> Bean Validation
        postRun("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("scenarioId")));
        // blank scenarioId
        postRun("{\"scenarioId\":\"  \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        // empty seeds list
        postRun("{\"scenarioId\":\"scn_run_validation\",\"seeds\":[]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("seeds")));
        // negative seed
        postRun("{\"scenarioId\":\"scn_run_validation\",\"seeds\":[-1]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        // duplicate seeds -> semantic error
        postRun("{\"scenarioId\":\"scn_run_validation\",\"seeds\":[1,1]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_RUN_REQUEST"))
                .andExpect(jsonPath("$.message").value("seeds must not contain duplicate values."));
        // unknown property (strict JSON)
        postRun("{\"scenarioId\":\"scn_run_validation\",\"horizon\":100}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.message").value("Unknown property 'horizon'."));
        // invalid detail enum value
        postRun("{\"scenarioId\":\"scn_run_validation\",\"detail\":\"verbose\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
        // wrong seed type
        postRun("{\"scenarioId\":\"scn_run_validation\",\"seeds\":[\"one\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
        // malformed body and missing body
        postRun("{ not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
        mockMvc.perform(post("/api/v1/sim-runs").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
        // float seed is rejected (accept-float-as-int is disabled)
        postRun("{\"scenarioId\":\"scn_run_validation\",\"seeds\":[1.5]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
    }

    @Test
    void createRunUnknownScenarioReturnsNotFound() throws Exception {
        postRun("{\"scenarioId\":\"scn_does_not_exist\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Scenario 'scn_does_not_exist' was not found."));
    }

    // ------------------------------------------------------------------ GET /sim-runs

    @Test
    void listRunsSupportsScenarioFilterAndNewestFirstOrdering() throws Exception {
        storeExample("scenario-inspection-line.json", "scn_run_list_a");
        storeExample("scenario-machining.json", "scn_run_list_b");

        JsonNode first = createRun("scn_run_list_a");
        Thread.sleep(5);
        JsonNode second = createRun("scn_run_list_b");
        Thread.sleep(5);
        JsonNode third = createRun("scn_run_list_a");

        JsonNode all = body(mockMvc.perform(get("/api/v1/sim-runs")).andExpect(status().isOk()).andReturn());
        List<String> ids = new ArrayList<>();
        all.forEach(node -> ids.add(node.get("runId").asText()));
        // newest first among the runs of these two scenarios (other tests may add unrelated runs)
        assertTrue(ids.indexOf(third.get("runId").asText()) < ids.indexOf(first.get("runId").asText()));
        assertTrue(ids.indexOf(second.get("runId").asText()) < ids.indexOf(first.get("runId").asText()));
        assertEquals(third, all.get(ids.indexOf(third.get("runId").asText())));
        // timestamps are non-increasing
        for (int i = 0; i + 1 < all.size(); i++) {
            String a = all.get(i).get("createdAt").asText();
            String b = all.get(i + 1).get("createdAt").asText();
            assertTrue(a.compareTo(b) >= 0, "runs must be newest first: " + a + " < " + b);
        }

        JsonNode filtered = body(mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", "scn_run_list_a"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(List.of(third.get("runId").asText(), first.get("runId").asText()),
                List.of(filtered.get(0).get("runId").asText(), filtered.get(1).get("runId").asText()));
        assertEquals(2, filtered.size());
        assertTrue(body(mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", "scn_nothing"))
                .andExpect(status().isOk()).andReturn()).isEmpty());

        mockMvc.perform(get("/api/v1/sim-runs/{runId}", "run_ffffffffffffffff"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Simulation run 'run_ffffffffffffffff' was not found."));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}", "not-a-run"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ GET /sim-runs/{id}/events

    @Test
    void eventsEndpointStreamsNdjsonConformingToSimEventV1() throws Exception {
        String scenarioId = "scn_run_events";
        storeExample("scenario-inspection-line.json", scenarioId);
        JsonNode run = createRun(scenarioId);
        String runId = run.get("runId").asText();

        for (int seed : List.of(1, 2, 3)) {
            MvcResult result = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "" + seed))
                    .andExpect(status().isOk())
                    .andReturn();
            String contentType = result.getResponse().getContentType();
            assertNotNull(contentType);
            assertTrue(contentType.startsWith("application/x-ndjson"), "Content-Type was " + contentType);
            String text = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertTrue(text.endsWith("\n"), "NDJSON body must end with a newline");
            List<String> lines = nonEmptyLines(text);
            int expectedCount = run.get("kpis").get(seed - 1).get("eventCount").asInt();
            assertEquals(expectedCount, lines.size());
            assertEquals(expectedCount, text.chars().filter(c -> c == '\n').count());
            EventLogContractTest.assertLogConforms(lines, scenarioId + " seed " + seed);

            // first line is the shift turning on at t = 0 and timestamps never decrease
            SimEvent first = ScenarioTestFiles.mapper().readValue(lines.get(0), SimEvent.class);
            assertEquals(0.0, first.t(), 0.0);
            assertEquals("shift.change", first.type());
            double previous = -1.0;
            for (String line : lines) {
                SimEvent event = ScenarioTestFiles.mapper().readValue(line, SimEvent.class);
                assertTrue(event.t() >= previous, "t must be non-decreasing");
                previous = event.t();
            }
            SimEvent last = ScenarioTestFiles.mapper().readValue(lines.get(lines.size() - 1), SimEvent.class);
            assertTrue(last.t() <= 28800.0);
            // the body equals the persisted event file byte for byte
            byte[] onDisk = Files.readAllBytes(RUN_DIR.resolve(runId).resolve("events-" + seed + ".ndjson"));
            assertEquals(new String(onDisk, StandardCharsets.UTF_8), text);
        }

        // seed parameter omitted -> first seed of the run
        MvcResult defaulted = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult explicit = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "1"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(explicit.getResponse().getContentAsString(StandardCharsets.UTF_8),
                defaulted.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // href from eventLogRefs is directly usable
        String href = run.get("eventLogRefs").get(1).get("href").asText();
        mockMvc.perform(get(href))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/x-ndjson")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.parseMediaType("application/x-ndjson")));
    }

    @Test
    void eventsEndpointReturns404ForUnknownRunOrSeed() throws Exception {
        String scenarioId = "scn_run_events_404";
        storeExample("scenario-inspection-line.json", scenarioId);
        MvcResult created = postRun("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[4],\"detail\":\"standard\"}")
                .andExpect(status().isCreated()).andReturn();
        String runId = body(created).get("runId").asText();

        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_SEED_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Simulation run '" + runId + "' has no event log for seed 1."));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", "run_ffffffffffffffff").param("seed", "1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "4"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/x-ndjson")));
    }

    @Test
    void identicalRunsProduceIdenticalKpisAndByteIdenticalEventLogs() throws Exception {
        String scenarioId = "scn_run_repeat";
        storeExample("scenario-machining.json", scenarioId);
        MvcResult firstResult = postRun("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[101,102]}")
                .andExpect(status().isCreated()).andReturn();
        MvcResult secondResult = postRun("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[101,102]}")
                .andExpect(status().isCreated()).andReturn();
        JsonNode first = body(firstResult);
        JsonNode second = body(secondResult);
        assertNotEquals(first.get("runId").asText(), second.get("runId").asText());
        assertEquals(first.get("kpis"), second.get("kpis"));
        assertEquals(first.get("aggregate"), second.get("aggregate"));
        for (int seed : List.of(101, 102)) {
            String bodyA = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", first.get("runId").asText())
                            .param("seed", "" + seed)).andExpect(status().isOk()).andReturn()
                    .getResponse().getContentAsString(StandardCharsets.UTF_8);
            String bodyB = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", second.get("runId").asText())
                            .param("seed", "" + seed)).andExpect(status().isOk()).andReturn()
                    .getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertEquals(bodyA, bodyB, "same scenario + seed must reproduce the identical event log");
        }
    }

    // ------------------------------------------------------------------ POST /comparisons

    @Test
    void comparisonComputesDeltasAgainstFirstRunAndStationTable() throws Exception {
        storeExample("scenario-inspection-line.json", "scn_cmp_base");
        storeExample("scenario-machining.json", "scn_cmp_other");
        // faster variant of the inspection line: constant 6 s at st_40 instead of normal(12, 2)
        ObjectNode faster = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_cmp_fast");
        ScenarioTestFiles.station(faster, "st_40").putObject("process")
                .putObject("cycleTime").put("dist", "constant").put("value", 6);
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(faster.toString()))
                .andExpect(status().isCreated());

        JsonNode runA = createRun("scn_cmp_base");
        Thread.sleep(3);
        JsonNode runB = createRun("scn_cmp_fast");
        Thread.sleep(3);
        JsonNode runC = createRun("scn_cmp_other");
        String idA = runA.get("runId").asText();
        String idB = runB.get("runId").asText();
        String idC = runC.get("runId").asText();

        MvcResult result = postComparison("{\"runIds\":[\"" + idA + "\",\"" + idB + "\",\"" + idC + "\"]}")
                .andExpect(status().isOk())
                .andReturn();
        JsonNode comparison = body(result);
        assertEquals(idA, comparison.get("baselineRunId").asText());
        assertEquals("[\"" + idA + "\",\"" + idB + "\",\"" + idC + "\"]", comparison.get("runIds").toString());

        // per-run aggregate KPIs
        assertEquals(3, comparison.get("runs").size());
        assertEquals(idA, comparison.get("runs").get(0).get("runId").asText());
        assertEquals("scn_cmp_base", comparison.get("runs").get(0).get("scenarioId").asText());
        assertEquals(runA.get("aggregate"), comparison.get("runs").get(0).get("aggregate"));
        assertEquals(runB.get("aggregate"), comparison.get("runs").get(1).get("aggregate"));
        assertEquals(runC.get("aggregate"), comparison.get("runs").get(2).get("aggregate"));

        // scalar KPI rows in fixed order
        List<String> names = new ArrayList<>();
        comparison.get("kpis").forEach(row -> names.add(row.get("kpi").asText()));
        assertEquals(List.of("throughputUnits", "leadTimeAvgSec", "leadTimeP95Sec", "onTimeRate", "ordersCompleted",
                "ordersOnTime", "scrapUnits", "averageUtilization", "maximumUtilization"), names);

        JsonNode throughput = comparison.get("kpis").get(0);
        double baseThroughput = runA.get("aggregate").get("throughputUnits").asDouble();
        double fastThroughput = runB.get("aggregate").get("throughputUnits").asDouble();
        double otherThroughput = runC.get("aggregate").get("throughputUnits").asDouble();
        assertEquals("throughputUnits", throughput.get("kpi").asText());
        assertEquals(baseThroughput, throughput.get("baseline").asDouble(), 1e-12);
        assertEquals(idA, throughput.get("values").get(0).get("runId").asText());
        assertEquals(baseThroughput, throughput.get("values").get(0).get("value").asDouble(), 1e-12);
        assertEquals(0.0, throughput.get("values").get(0).get("absoluteDelta").asDouble(), 1e-12);
        assertEquals(0.0, throughput.get("values").get(0).get("percentageDelta").asDouble(), 1e-12);
        assertEquals(fastThroughput, throughput.get("values").get(1).get("value").asDouble(), 1e-12);
        assertEquals(fastThroughput - baseThroughput, throughput.get("values").get(1).get("absoluteDelta").asDouble(), 1e-12);
        assertEquals((fastThroughput - baseThroughput) / baseThroughput * 100.0,
                throughput.get("values").get(1).get("percentageDelta").asDouble(), 1e-9);
        assertEquals(otherThroughput - baseThroughput, throughput.get("values").get(2).get("absoluteDelta").asDouble(), 1e-12);
        assertEquals((otherThroughput - baseThroughput) / baseThroughput * 100.0,
                throughput.get("values").get(2).get("percentageDelta").asDouble(), 1e-9);

        // inspection (scrap 0) as baseline: machining scrap > 0 -> absolute delta present, percentage omitted
        JsonNode scrapRow = comparison.get("kpis").get(6);
        assertEquals("scrapUnits", scrapRow.get("kpi").asText());
        double baseScrap = runA.get("aggregate").get("scrapUnits").asDouble();
        double otherScrap = runC.get("aggregate").get("scrapUnits").asDouble();
        assertEquals(0.0, baseScrap, 0.0);
        assertTrue(otherScrap > 0.0);
        assertEquals(otherScrap, scrapRow.get("values").get(2).get("absoluteDelta").asDouble(), 1e-12);
        assertFalse(scrapRow.get("values").get(2).has("percentageDelta"), "percentage is omitted when baseline is 0");

        // every row matches the delta formula
        for (JsonNode row : comparison.get("kpis")) {
            double baseline = row.get("baseline").asDouble();
            JsonNode cells = row.get("values");
            assertEquals(3, cells.size());
            for (int i = 0; i < 3; i++) {
                double value = cells.get(i).get("value").asDouble();
                assertEquals(value - baseline, cells.get(i).get("absoluteDelta").asDouble(), 1e-9);
                if (i == 0) {
                    assertEquals(0.0, cells.get(i).get("percentageDelta").asDouble(), 1e-12);
                } else if (baseline != 0.0) {
                    assertEquals((value - baseline) / baseline * 100.0,
                            cells.get(i).get("percentageDelta").asDouble(), 1e-7);
                } else {
                    assertFalse(cells.get(i).has("percentageDelta"));
                }
                assertEquals(List.of(idA, idB, idC).get(i), cells.get(i).get("runId").asText());
            }
        }

        // per-station utilization table: sorted by stationId, with deltas
        JsonNode stations = comparison.get("stations");
        assertEquals(4, stations.size());
        List<String> stationIds = new ArrayList<>();
        stations.forEach(row -> stationIds.add(row.get("stationId").asText()));
        assertEquals(List.of("st_10", "st_20", "st_30", "st_40"), stationIds);
        JsonNode st40 = stations.get(3);
        double baseSt40 = stationUtilization(runA, "st_40");
        double fastSt40 = stationUtilization(runB, "st_40");
        assertEquals(baseSt40, st40.get("baseline").asDouble(), 1e-12);
        assertEquals(baseSt40, st40.get("values").get(0).get("utilization").asDouble(), 1e-12);
        assertEquals(0.0, st40.get("values").get(0).get("absoluteDelta").asDouble(), 1e-12);
        assertEquals(fastSt40, st40.get("values").get(1).get("utilization").asDouble(), 1e-12);
        assertEquals(fastSt40 - baseSt40, st40.get("values").get(1).get("absoluteDelta").asDouble(), 1e-12);
        assertEquals((fastSt40 - baseSt40) / baseSt40 * 100.0,
                st40.get("values").get(1).get("percentageDelta").asDouble(), 1e-9);
        // st_40 is the bottleneck of both inspection variants; the faster cycle lowers its utilization
        assertTrue(fastSt40 < baseSt40, "faster st_40 must have lower utilization");

        // determinism: repeating the same comparison returns the identical body
        MvcResult repeated = postComparison("{\"runIds\":[\"" + idA + "\",\"" + idB + "\",\"" + idC + "\"]}")
                .andExpect(status().isOk()).andReturn();
        assertEquals(comparison, body(repeated));
    }

    @Test
    void comparisonWithDifferentStationSetsLeavesMissingStationsEmpty() throws Exception {
        storeExample("scenario-inspection-line.json", "scn_cmp_full");
        storeCustom(TestScenarios.line("scn_cmp_small")
                .horizon(100)
                .station(TestScenarios.station("st_10").cycle(TestScenarios.constant(8)).in(5).out(5))
                .station(TestScenarios.station("st_20").cycle(TestScenarios.constant(6)).in(5).out(5))
                .product("p_A", "st_10", "st_20")
                .order("wo_1", "p_A", 5)
                .aisles());
        String fullRun = createRun("scn_cmp_full").get("runId").asText();
        String smallRun = createRun("scn_cmp_small").get("runId").asText();

        // small run as baseline: st_30 / st_40 are missing in the baseline
        JsonNode comparison = body(postComparison("{\"runIds\":[\"" + smallRun + "\",\"" + fullRun + "\"]}")
                .andExpect(status().isOk()).andReturn());
        JsonNode stations = comparison.get("stations");
        assertEquals(4, stations.size());
        assertEquals("st_10", stations.get(0).get("stationId").asText());
        assertEquals("st_40", stations.get(3).get("stationId").asText());
        JsonNode st40 = stations.get(3);
        assertFalse(st40.has("baseline"), "baseline is omitted when the baseline run has no such station");
        JsonNode smallCell = st40.get("values").get(0);
        JsonNode fullCell = st40.get("values").get(1);
        assertEquals(smallRun, smallCell.get("runId").asText());
        assertFalse(smallCell.has("utilization"), "missing station cells omit utilization");
        assertFalse(smallCell.has("absoluteDelta"));
        assertFalse(smallCell.has("percentageDelta"));
        assertEquals(fullRun, fullCell.get("runId").asText());
        assertTrue(fullCell.get("utilization").asDouble() > 0.0);
        assertFalse(fullCell.has("absoluteDelta"), "no delta without a baseline value");
        assertFalse(fullCell.has("percentageDelta"));
        // st_10 exists in both: deltas are computed against the small run's utilization
        JsonNode st10 = stations.get(0);
        double base = st10.get("baseline").asDouble();
        double other = st10.get("values").get(1).get("utilization").asDouble();
        assertEquals(base, st10.get("values").get(0).get("utilization").asDouble(), 1e-12);
        assertEquals(other - base, st10.get("values").get(1).get("absoluteDelta").asDouble(), 1e-12);
    }

    @Test
    void comparisonValidatesItsRequest() throws Exception {
        storeExample("scenario-inspection-line.json", "scn_cmp_errors");
        String runId = createRun("scn_cmp_errors").get("runId").asText();

        postComparison("{\"runIds\":[\"" + runId + "\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("runIds")));
        postComparison("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        postComparison("{\"runIds\":[\"" + runId + "\",\"  \"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        postComparison("{\"runIds\":[\"" + runId + "\",\"" + runId + "\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_COMPARISON_REQUEST"))
                .andExpect(jsonPath("$.message").value("runIds must be distinct."));
        postComparison("{\"runIds\":[\"" + runId + "\",\"run_0000000000000000\"]}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Simulation run 'run_0000000000000000' was not found."));
        postComparison("{\"runIds\":[\"" + runId + "\",\"" + runId + "\"],\"extra\":1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
        postComparison("{ not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_JSON"));
    }

    private static double stationUtilization(JsonNode run, String stationId) {
        for (JsonNode station : run.get("aggregate").get("stations")) {
            if (station.get("stationId").asText().equals(stationId)) {
                return station.get("utilization").asDouble();
            }
        }
        throw new AssertionError("No aggregate station " + stationId);
    }
}
