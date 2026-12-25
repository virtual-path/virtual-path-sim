package com.virtualpath.sim.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.run.AsyncRunService;
import com.virtualpath.sim.run.DesRunSimulator;
import com.virtualpath.sim.run.PreparedRun;
import com.virtualpath.sim.run.RunSimulator;
import com.virtualpath.sim.run.SimulationOutcome;
import com.virtualpath.sim.support.ScenarioTestFiles;
import com.virtualpath.sim.support.TestScenarios;

/**
 * End-to-end async run tests: 202 QUEUED submission (query parameter and body field), polling to
 * COMPLETED, event log availability only after completion, validation before enqueue, FAILED
 * records with error messages and queue-full rejection (503). Uses a deliberately tiny executor
 * (1 thread, queue 1) and a test {@link RunSimulator} that can block or fail on demand.
 */
@SpringBootTest(properties = {
        "sim.async.core-pool-size=1",
        "sim.async.max-pool-size=1",
        "sim.async.queue-capacity=1",
        "sim.async.await-termination-seconds=5"
})
@AutoConfigureMockMvc
@Import(AsyncRunControllerTest.SimulatorTestConfig.class)
class AsyncRunControllerTest {

    private static final Path ROOT = createTempDir();
    private static final Path SCENARIO_DIR = ROOT.resolve("scenarios");
    private static final Path RUN_DIR = ROOT.resolve("runs");
    private static final Path SNAPSHOT_DIR = ROOT.resolve("snapshots");

    private static final Pattern RUN_ID = Pattern.compile("run_[0-9a-f]{16}");
    private static final Pattern TIMESTAMP = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");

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

    @Autowired
    private ControllableSimulator simulator;

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("vpsim-async-it-");
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot create temporary test directory", ex);
        }
    }

    @AfterEach
    void resetSimulator() {
        simulator.releaseAll();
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

    // ------------------------------------------------------------------ test doubles

    @TestConfiguration(proxyBeanMethods = false)
    static class SimulatorTestConfig {

        @Bean
        @Primary
        ControllableSimulator controllableSimulator() {
            return new ControllableSimulator();
        }
    }

    /**
     * Wraps the real DES simulator; scenarios registered as blocking wait until released (to hold
     * the single worker thread) and scenarios registered as failing throw (to exercise FAILED).
     */
    static final class ControllableSimulator implements RunSimulator {

        private final DesRunSimulator delegate = new DesRunSimulator();
        private final Set<String> blocking = ConcurrentHashMap.newKeySet();
        private final Set<String> failing = ConcurrentHashMap.newKeySet();
        private volatile CountDownLatch release = new CountDownLatch(0);
        private volatile CountDownLatch started = new CountDownLatch(0);

        void block(String scenarioId) {
            release = new CountDownLatch(1);
            started = new CountDownLatch(1);
            blocking.add(scenarioId);
        }

        void awaitBlockedWorkerStarted() throws InterruptedException {
            assertTrue(started.await(5, TimeUnit.SECONDS), "async worker did not reach the simulator in time");
        }

        void releaseAll() {
            blocking.clear();
            failing.clear();
            release.countDown();
        }

        void failOn(String scenarioId) {
            failing.add(scenarioId);
        }

        @Override
        public SimulationOutcome simulate(PreparedRun prepared) {
            String scenarioId = prepared.scenario().scenarioId();
            if (blocking.contains(scenarioId)) {
                started.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("timed out waiting for the test to release the async worker");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while blocked", ex);
                }
            }
            if (failing.contains(scenarioId)) {
                throw new IllegalStateException("simulated kernel failure for " + scenarioId);
            }
            return delegate.simulate(prepared);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static TestScenarios.ScenarioBuilder smallScenario(String scenarioId) {
        return TestScenarios.line(scenarioId)
                .name("Async run test scenario")
                .horizon(100.0)
                .station(TestScenarios.station("st_10").cycle(TestScenarios.constant(5)))
                .product("p_A", "st_10")
                .order("wo_1", "p_A", 2)
                .seeds(1);
    }

    private void storeScenario(TestScenarios.ScenarioBuilder builder) throws Exception {
        ObjectNode payload = objectMapper.valueToTree(builder.build());
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(payload.toString()))
                .andExpect(status().isCreated());
    }

    private JsonNode body(MvcResult result) throws IOException {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private MvcResult postAsync(String scenarioId) throws Exception {
        return mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\"}"))
                .andReturn();
    }

    private JsonNode getRun(String runId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/sim-runs/{runId}", runId))
                .andExpect(status().isOk())
                .andReturn();
        return body(result);
    }

    private JsonNode awaitTerminalStatus(String runId, String expectedStatus) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        JsonNode last = null;
        while (System.nanoTime() < deadline) {
            last = getRun(runId);
            String status = last.get("status").asText();
            if (expectedStatus.equals(status)) {
                return last;
            }
            if (("COMPLETED".equals(status) || "FAILED".equals(status)) && !expectedStatus.equals(status)) {
                fail("Run " + runId + " reached " + status + " instead of " + expectedStatus + ": " + last);
            }
            Thread.sleep(10);
        }
        fail("Timed out waiting for run " + runId + " to reach " + expectedStatus + "; last=" + last);
        return null;
    }

    private List<String> eventsLines(String runId, String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events" + query, runId))
                .andExpect(status().isOk())
                .andReturn();
        return nonEmptyLines(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static List<String> nonEmptyLines(String text) {
        return Stream.of(text.split("\n", -1)).filter(line -> !line.isEmpty()).toList();
    }

    private static void assertQueuedRecord(JsonNode queued, String scenarioId) {
        assertTrue(RUN_ID.matcher(queued.get("runId").asText()).matches(), "bad runId " + queued.get("runId").asText());
        assertEquals(scenarioId, queued.get("scenarioId").asText());
        assertEquals("QUEUED", queued.get("status").asText());
        assertTrue(TIMESTAMP.matcher(queued.get("createdAt").asText()).matches(), queued.get("createdAt").asText());
        assertEquals("standard", queued.get("detail").asText());
        assertEquals("[1]", queued.get("seeds").toString());
        assertTrue(queued.get("kpis").isArray() && queued.get("kpis").isEmpty(), "QUEUED run must have no KPIs");
        assertTrue(queued.get("eventLogRefs").isArray() && queued.get("eventLogRefs").isEmpty());
        assertFalse(queued.has("aggregate"), "QUEUED run must omit aggregate");
        assertFalse(queued.has("error"), "QUEUED run must omit error");
    }

    // ------------------------------------------------------------------ lifecycle

    @Test
    void asyncQueryParamReturns202QueuedThenCompletesAndServesEvents() throws Exception {
        String scenarioId = "scn_async_ok";
        storeScenario(smallScenario(scenarioId));

        MvcResult accepted = postAsync(scenarioId);
        assertEquals(202, accepted.getResponse().getStatus());
        JsonNode queued = body(accepted);
        assertQueuedRecord(queued, scenarioId);
        String runId = queued.get("runId").asText();
        String location = accepted.getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.endsWith("/api/v1/sim-runs/" + runId), "Location was " + location);
        assertFalse(location.contains("async="), "Location must not leak the async query parameter: " + location);
        // the QUEUED record is already persisted on disk when 202 is returned
        assertTrue(Files.isRegularFile(RUN_DIR.resolve(runId).resolve("run.json")));

        JsonNode completed = awaitTerminalStatus(runId, "COMPLETED");
        assertEquals("COMPLETED", completed.get("status").asText());
        assertFalse(completed.has("error"));
        assertEquals(1, completed.get("kpis").size());
        JsonNode kpi = completed.get("kpis").get(0);
        assertEquals(1, kpi.get("seed").asInt());
        assertEquals(scenarioId, kpi.get("scenarioId").asText());
        assertEquals(2, kpi.get("throughputUnits").asInt());
        assertEquals(1, kpi.get("ordersCompleted").asInt());
        assertTrue(kpi.get("eventCount").asInt() > 0);
        assertEquals(2.0, completed.get("aggregate").get("throughputUnits").asDouble(), 1e-12);
        assertEquals(1, completed.get("eventLogRefs").size());
        assertEquals(kpi.get("eventCount").asInt(), completed.get("eventLogRefs").get(0).get("events").asInt());
        assertEquals("events-1.ndjson", completed.get("eventLogRefs").get(0).get("file").asText());
        assertEquals("/api/v1/sim-runs/" + runId + "/events?seed=1",
                completed.get("eventLogRefs").get(0).get("href").asText());

        // persisted run.json round-trips through the strict mapper
        var fromDisk = ScenarioTestFiles.mapper().readValue(RUN_DIR.resolve(runId).resolve("run.json").toFile(),
                com.virtualpath.sim.run.SimRunRecord.class);
        assertEquals("COMPLETED", fromDisk.status());
        assertEquals(runId, fromDisk.runId());
        assertEquals(kpi.get("eventCount").asInt(), fromDisk.kpis().get(0).eventCount());

        // event log is served now and matches the persisted file
        List<String> lines = eventsLines(runId, "?seed=1");
        assertEquals(kpi.get("eventCount").asInt(), lines.size());
        assertEquals(Files.readAllLines(RUN_DIR.resolve(runId).resolve("events-1.ndjson"), StandardCharsets.UTF_8), lines);

        // async execution produces exactly the same results as a synchronous run of the same scenario
        MvcResult syncResult = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode syncRun = body(syncResult);
        assertEquals("COMPLETED", syncRun.get("status").asText());
        assertEquals(syncRun.get("kpis"), completed.get("kpis"));
        assertEquals(syncRun.get("aggregate"), completed.get("aggregate"));
        List<String> syncLines = eventsLines(syncRun.get("runId").asText(), "?seed=1");
        assertEquals(syncLines, lines, "async and sync runs must produce byte-identical event logs");
    }

    @Test
    void asyncBodyFieldIsSupportedAndQueryParamTakesPrecedence() throws Exception {
        String scenarioId = "scn_async_body";
        storeScenario(smallScenario(scenarioId));

        // body field async=true -> 202 QUEUED
        MvcResult bodyAsync = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"async\":true}"))
                .andExpect(status().isAccepted())
                .andReturn();
        JsonNode queued = body(bodyAsync);
        assertQueuedRecord(queued, scenarioId);
        awaitTerminalStatus(queued.get("runId").asText(), "COMPLETED");

        // body field async=false -> synchronous 201 COMPLETED
        MvcResult bodySync = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"async\":false}"))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals("COMPLETED", body(bodySync).get("status").asText());

        // query param false overrides body async=true -> synchronous 201 COMPLETED
        MvcResult queryWinsSync = mockMvc.perform(post("/api/v1/sim-runs").param("async", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"async\":true}"))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals("COMPLETED", body(queryWinsSync).get("status").asText());
        assertEquals(1, body(queryWinsSync).get("kpis").size());

        // query param true overrides body async=false -> 202 QUEUED
        MvcResult queryWinsAsync = mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"async\":false}"))
                .andExpect(status().isAccepted())
                .andReturn();
        JsonNode queuedAgain = body(queryWinsAsync);
        assertQueuedRecord(queuedAgain, scenarioId);
        awaitTerminalStatus(queuedAgain.get("runId").asText(), "COMPLETED");

        // sync runs never return QUEUED and async runs always start QUEUED
        assertFalse(body(queryWinsSync).get("status").asText().equals("QUEUED"));
    }

    @Test
    void syncRunRemainsTheDefault() throws Exception {
        String scenarioId = "scn_async_sync_default";
        storeScenario(smallScenario(scenarioId));

        MvcResult defaultResult = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode run = body(defaultResult);
        assertEquals("COMPLETED", run.get("status").asText());
        assertEquals(1, run.get("kpis").size());
        assertEquals(2.0, run.get("aggregate").get("throughputUnits").asDouble(), 1e-12);
        assertTrue(defaultResult.getResponse().getHeader("Location").endsWith("/api/v1/sim-runs/" + run.get("runId").asText()));

        MvcResult explicitFalse = mockMvc.perform(post("/api/v1/sim-runs").param("async", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals("COMPLETED", body(explicitFalse).get("status").asText());
    }

    // ------------------------------------------------------------------ validation before enqueue

    @Test
    void asyncSubmissionValidatesBeforeEnqueue() throws Exception {
        String validId = "scn_async_validation";
        storeScenario(smallScenario(validId));
        String invalidId = "scn_async_invalid";
        storeScenario(TestScenarios.line(invalidId)
                .horizon(100.0)
                .station(TestScenarios.station("st_10").cycle(TestScenarios.constant(5)))
                .product("p_A", "st_missing")
                .order("wo_1", "p_A", 1)
                .seeds(1));

        // unknown scenario -> 404, no run created
        mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"scn_async_unknown\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SCENARIO_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", "scn_async_unknown"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // rule violations -> 422 SCENARIO_INVALID, no run created
        mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + invalidId + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("SCENARIO_INVALID"))
                .andExpect(jsonPath("$.validation.valid").value(false));
        mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", invalidId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // duplicate seeds -> 400 INVALID_RUN_REQUEST, no run created
        mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + validId + "\",\"seeds\":[1,1]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_RUN_REQUEST"));
        // bean validation failure -> 400 VALIDATION_FAILED, no run created
        mockMvc.perform(post("/api/v1/sim-runs").param("async", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", validId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ------------------------------------------------------------------ not-completed events

    @Test
    void eventsReturn409WhileAsyncRunIsRunning() throws Exception {
        String scenarioId = "scn_async_running";
        storeScenario(smallScenario(scenarioId));
        simulator.block(scenarioId);

        MvcResult accepted = postAsync(scenarioId);
        assertEquals(202, accepted.getResponse().getStatus());
        String runId = body(accepted).get("runId").asText();
        simulator.awaitBlockedWorkerStarted();

        // worker has transitioned the persisted record to RUNNING and is blocked inside the simulator
        JsonNode running = getRun(runId);
        assertEquals("RUNNING", running.get("status").asText());
        assertTrue(running.get("kpis").isEmpty());
        assertFalse(running.has("aggregate"));
        assertFalse(running.has("error"));

        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RUN_NOT_COMPLETED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(runId)))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("RUNNING")));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "1").param("limit", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RUN_NOT_COMPLETED"));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "99"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RUN_NOT_COMPLETED"));
        // the persisted run.json also shows RUNNING while the worker is blocked
        JsonNode onDisk = objectMapper.readTree(RUN_DIR.resolve(runId).resolve("run.json").toFile());
        assertEquals("RUNNING", onDisk.get("status").asText());

        simulator.releaseAll();
        JsonNode completed = awaitTerminalStatus(runId, "COMPLETED");
        int eventCount = completed.get("kpis").get(0).get("eventCount").asInt();
        assertEquals(eventCount, eventsLines(runId, "").size());
        assertEquals(eventCount, eventsLines(runId, "?seed=1&limit=100000").size());
    }

    // ------------------------------------------------------------------ failure

    @Test
    void failedAsyncRunIsRecordedWithErrorAndHasNoEvents() throws Exception {
        String scenarioId = "scn_async_fail";
        storeScenario(smallScenario(scenarioId));
        simulator.failOn(scenarioId);

        MvcResult accepted = postAsync(scenarioId);
        assertEquals(202, accepted.getResponse().getStatus());
        JsonNode queued = body(accepted);
        assertQueuedRecord(queued, scenarioId);
        String runId = queued.get("runId").asText();

        JsonNode failed = awaitTerminalStatus(runId, "FAILED");
        assertEquals("FAILED", failed.get("status").asText());
        assertEquals("simulated kernel failure for " + scenarioId, failed.get("error").asText());
        assertTrue(failed.get("kpis").isArray() && failed.get("kpis").isEmpty());
        assertTrue(failed.get("eventLogRefs").isArray() && failed.get("eventLogRefs").isEmpty());
        assertFalse(failed.has("aggregate"));
        assertEquals(runId, failed.get("runId").asText());
        assertEquals(scenarioId, failed.get("scenarioId").asText());
        assertEquals(queued.get("createdAt").asText(), failed.get("createdAt").asText());

        // FAILED runs have no event logs
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RUN_NOT_COMPLETED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("FAILED")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("simulated kernel failure")));

        // error persists on disk and reloads through the strict mapper
        JsonNode onDisk = objectMapper.readTree(RUN_DIR.resolve(runId).resolve("run.json").toFile());
        assertEquals("FAILED", onDisk.get("status").asText());
        assertEquals("simulated kernel failure for " + scenarioId, onDisk.get("error").asText());
        var reloaded = ScenarioTestFiles.mapper().readValue(RUN_DIR.resolve(runId).resolve("run.json").toFile(),
                com.virtualpath.sim.run.SimRunRecord.class);
        assertEquals("FAILED", reloaded.status());
        assertEquals("simulated kernel failure for " + scenarioId, reloaded.error());

        // list endpoint exposes the failed run with its error
        MvcResult listed = mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", scenarioId))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode runs = body(listed);
        assertEquals(1, runs.size());
        assertEquals(runId, runs.get(0).get("runId").asText());
        assertEquals("FAILED", runs.get(0).get("status").asText());
        assertEquals("simulated kernel failure for " + scenarioId, runs.get(0).get("error").asText());
    }

    // ------------------------------------------------------------------ queue full

    @Test
    void queueFullRejectsWith503AndRecordsRunAsFailed() throws Exception {
        String scenarioId = "scn_async_queue";
        storeScenario(smallScenario(scenarioId));
        simulator.block(scenarioId);

        // run A occupies the single worker thread
        MvcResult first = postAsync(scenarioId);
        assertEquals(202, first.getResponse().getStatus());
        String runA = body(first).get("runId").asText();
        simulator.awaitBlockedWorkerStarted();

        // run B fills the single queue slot
        MvcResult second = postAsync(scenarioId);
        assertEquals(202, second.getResponse().getStatus());
        String runB = body(second).get("runId").asText();
        assertEquals("QUEUED", getRun(runB).get("status").asText());

        // run C is rejected: queue full and worker busy -> 503 RUN_QUEUE_FULL
        MvcResult rejected = postAsync(scenarioId);
        assertEquals(503, rejected.getResponse().getStatus());
        JsonNode error = body(rejected);
        assertEquals("RUN_QUEUE_FULL", error.get("error").asText());
        assertTrue(error.get("message").asText().contains("queue is full"), error.get("message").asText());
        Matcher matcher = RUN_ID.matcher(error.get("message").asText());
        assertTrue(matcher.find(), "rejection message should name the rejected run: " + error);
        String runC = matcher.group();

        JsonNode failed = getRun(runC);
        assertEquals("FAILED", failed.get("status").asText());
        assertEquals(AsyncRunService.REJECTED_ERROR, failed.get("error").asText());
        assertTrue(failed.get("kpis").isEmpty());
        assertFalse(failed.has("aggregate"));
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runC))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RUN_NOT_COMPLETED"));
        assertTrue(Files.isRegularFile(RUN_DIR.resolve(runC).resolve("run.json")));

        // releasing the worker drains the queue: A and B both complete, C stays FAILED
        simulator.releaseAll();
        assertEquals("COMPLETED", awaitTerminalStatus(runA, "COMPLETED").get("status").asText());
        assertEquals("COMPLETED", awaitTerminalStatus(runB, "COMPLETED").get("status").asText());

        MvcResult listed = mockMvc.perform(get("/api/v1/sim-runs").param("scenarioId", scenarioId))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode runs = body(listed);
        assertEquals(3, runs.size());
        int completed = 0;
        int failedCount = 0;
        for (JsonNode run : runs) {
            if ("COMPLETED".equals(run.get("status").asText())) {
                completed++;
            } else if ("FAILED".equals(run.get("status").asText())) {
                failedCount++;
                assertEquals(runC, run.get("runId").asText());
                assertEquals(AsyncRunService.REJECTED_ERROR, run.get("error").asText());
            }
        }
        assertEquals(2, completed);
        assertEquals(1, failedCount);

        // the rejection did not consume capacity: a fresh async run is accepted again
        MvcResult afterDrain = postAsync(scenarioId);
        assertEquals(202, afterDrain.getResponse().getStatus());
        String runD = body(afterDrain).get("runId").asText();
        assertEquals("COMPLETED", awaitTerminalStatus(runD, "COMPLETED").get("status").asText());
    }
}
