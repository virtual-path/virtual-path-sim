package com.virtualpath.sim.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.des.DesKernel;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimEventJson;
import com.virtualpath.sim.des.SimulationResult;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;
import com.virtualpath.sim.support.TestScenarios;

/**
 * Async run lifecycle support in {@link FileRunStore}: {@code createPending}, {@code update},
 * {@code complete} and restart recovery of unfinished records.
 */
class FileRunStoreAsyncTest {

    private static final String CREATED_AT = "2026-12-25T10:00:00.000Z";

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    private static Scenario smallScenario(String scenarioId) {
        return TestScenarios.line(scenarioId)
                .horizon(100.0)
                .station(TestScenarios.station("st_10").cycle(TestScenarios.constant(5)))
                .product("p_A", "st_10")
                .order("wo_1", "p_A", 2)
                .seeds(1)
                .build();
    }

    private static SimulationResult simulate(Scenario scenario, int seed) {
        return new DesKernel().run(scenario, seed, SimulationDetail.standard);
    }

    private static SimRunRecord pending(String runId, String scenarioId, String status, String error) {
        return new SimRunRecord(runId, scenarioId, status, CREATED_AT, SimulationDetail.standard, List.of(1),
                List.of(), null, List.of(), error);
    }

    private static SimRunRecord completed(String runId, Scenario scenario, SimulationResult result) {
        List<SimEvent> events = result.events();
        EventLogRef ref = new EventLogRef(1, events.size(), "events-1.ndjson",
                "/api/v1/sim-runs/" + runId + "/events?seed=1");
        return new SimRunRecord(runId, scenario.scenarioId(), SimRunRecord.STATUS_COMPLETED, CREATED_AT,
                SimulationDetail.standard, List.of(1), List.of(result.kpi()), KpiAggregator.aggregate(List.of(result.kpi())),
                List.of(ref), null);
    }

    @Test
    void pendingUpdateAndCompleteTransitionsPersistRecordAndEvents(@TempDir Path directory) throws Exception {
        Scenario scenario = smallScenario("scn_async_store");
        SimulationResult result = simulate(scenario, 1);
        String runId = "run_00000000000000d1";
        FileRunStore store = new FileRunStore(directory, mapper);

        // 1) QUEUED: record persisted without event logs
        SimRunRecord queued = pending(runId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null);
        assertEquals(queued, store.createPending(queued));
        assertEquals(queued, store.findById(runId).orElseThrow());
        assertEquals(List.of(queued), store.findAll());
        assertEquals(List.of(queued), store.findByScenarioId(scenario.scenarioId()));
        assertTrue(store.eventLogFile(runId, 1).isEmpty());
        assertFalse(Files.exists(directory.resolve(runId).resolve("events-1.ndjson")));
        SimRunRecord onDiskQueued = mapper.readValue(directory.resolve(runId).resolve("run.json").toFile(),
                SimRunRecord.class);
        assertEquals(queued, onDiskQueued);
        assertNull(onDiskQueued.error());
        assertNull(onDiskQueued.aggregate());
        assertFalse(Files.readString(directory.resolve(runId).resolve("run.json")).contains("\"error\""));
        assertFalse(Files.readString(directory.resolve(runId).resolve("run.json")).contains("\"aggregate\""));

        // 2) RUNNING: record replaced in place, no event logs yet
        SimRunRecord running = pending(runId, scenario.scenarioId(), SimRunRecord.STATUS_RUNNING, null);
        assertEquals(running, store.update(running));
        assertEquals(running, store.findById(runId).orElseThrow());
        assertEquals(running, mapper.readValue(directory.resolve(runId).resolve("run.json").toFile(),
                SimRunRecord.class));
        assertTrue(store.eventLogFile(runId, 1).isEmpty());

        // 3) COMPLETED: event log written first, then the finished record published
        SimRunRecord completed = completed(runId, scenario, result);
        assertEquals(completed, store.complete(completed, Map.of(1, result.events())));
        assertEquals(completed, store.findById(runId).orElseThrow());
        assertEquals(completed, mapper.readValue(directory.resolve(runId).resolve("run.json").toFile(),
                SimRunRecord.class));
        Path eventsFile = store.eventLogFile(runId, 1).orElseThrow();
        List<String> expectedLines = result.events().stream().map(SimEventJson::toLine).toList();
        assertEquals(expectedLines, Files.readAllLines(eventsFile, StandardCharsets.UTF_8));
        assertEquals(completed.kpis().get(0).eventCount(), expectedLines.size());
        assertEquals(expectedLines.size(), completed.eventLogRefs().get(0).events());

        // reload from disk: COMPLETED runs are unchanged
        FileRunStore reloaded = new FileRunStore(directory, mapper);
        assertEquals(List.of(completed), reloaded.findAll());
        assertEquals(completed, reloaded.findById(runId).orElseThrow());
        assertEquals(eventsFile, reloaded.eventLogFile(runId, 1).orElseThrow());

        // a FAILED record keeps its error message across reloads
        SimRunRecord failed = pending(runId, scenario.scenarioId(), SimRunRecord.STATUS_FAILED, "kernel exploded");
        store.update(failed);
        assertEquals(failed, store.findById(runId).orElseThrow());
        FileRunStore reloadedFailed = new FileRunStore(directory, mapper);
        assertEquals(failed, reloadedFailed.findById(runId).orElseThrow());
        assertEquals("kernel exploded", reloadedFailed.findById(runId).orElseThrow().error());
        assertTrue(Files.readString(directory.resolve(runId).resolve("run.json")).contains("\"error\" : \"kernel exploded\""));
    }

    @Test
    void invalidLifecycleCallsAreRejected(@TempDir Path directory) {
        Scenario scenario = smallScenario("scn_async_store_errors");
        SimulationResult result = simulate(scenario, 1);
        FileRunStore store = new FileRunStore(directory, mapper);

        // update of an unknown run
        RunStorageException missingUpdate = assertThrows(RunStorageException.class,
                () -> store.update(pending("run_00000000000000d9", scenario.scenarioId(), SimRunRecord.STATUS_RUNNING, null)));
        assertTrue(missingUpdate.getMessage().contains("does not exist"));

        // duplicate pending creation and invalid ids
        String runId = "run_00000000000000d2";
        store.createPending(pending(runId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null));
        RunStorageException duplicate = assertThrows(RunStorageException.class,
                () -> store.createPending(pending(runId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null)));
        assertTrue(duplicate.getMessage().contains("already exists"));
        assertThrows(RunStorageException.class,
                () -> store.createPending(pending("bad-id", scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null)));
        assertThrows(RunStorageException.class,
                () -> store.update(pending("../escape", scenario.scenarioId(), SimRunRecord.STATUS_RUNNING, null)));

        // completing without the event log of every seed fails and leaves the pending record untouched
        SimRunRecord completed = completed(runId, scenario, result);
        RunStorageException missingEvents = assertThrows(RunStorageException.class,
                () -> store.complete(completed, Map.of()));
        assertTrue(missingEvents.getMessage().contains("Missing event log for seed 1"));
        assertEquals(SimRunRecord.STATUS_QUEUED, store.findById(runId).orElseThrow().status());
        assertFalse(Files.exists(directory.resolve(runId).resolve("events-1.ndjson")));
        assertTrue(store.eventLogFile(runId, 1).isEmpty());

        // complete() on an unknown run publishes the finished run directly (like create)
        String directId = "run_00000000000000d3";
        SimRunRecord direct = completed(directId, scenario, result);
        assertEquals(direct, store.complete(direct, Map.of(1, result.events())));
        assertEquals(direct, store.findById(directId).orElseThrow());
        assertTrue(store.eventLogFile(directId, 1).isPresent());
    }

    @Test
    void unfinishedRunsAreMarkedFailedOnReload(@TempDir Path directory) throws Exception {
        Scenario scenario = smallScenario("scn_async_recover");
        SimulationResult result = simulate(scenario, 1);
        FileRunStore store = new FileRunStore(directory, mapper);

        String queuedId = "run_00000000000000e1";
        String runningId = "run_00000000000000e2";
        String failedId = "run_00000000000000e3";
        String completedId = "run_00000000000000e4";
        String legacyBrokenId = "run_00000000000000e5";

        store.createPending(pending(queuedId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null));
        store.createPending(pending(runningId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null));
        store.update(pending(runningId, scenario.scenarioId(), SimRunRecord.STATUS_RUNNING, null));
        store.createPending(pending(failedId, scenario.scenarioId(), SimRunRecord.STATUS_QUEUED, null));
        store.update(pending(failedId, scenario.scenarioId(), SimRunRecord.STATUS_FAILED, "original failure"));
        SimRunRecord completed = completed(completedId, scenario, result);
        store.create(completed, Map.of(1, result.events()));

        // a legacy record claiming COMPLETED without aggregate KPIs is still skipped
        ObjectNode broken = mapper.createObjectNode();
        broken.put("runId", legacyBrokenId);
        broken.put("scenarioId", scenario.scenarioId());
        broken.put("status", SimRunRecord.STATUS_COMPLETED);
        broken.put("createdAt", CREATED_AT);
        broken.put("detail", "standard");
        broken.putArray("seeds").add(1);
        broken.putArray("kpis");
        broken.putArray("eventLogRefs");
        Files.createDirectories(directory.resolve(legacyBrokenId));
        mapper.writerWithDefaultPrettyPrinter().writeValue(directory.resolve(legacyBrokenId).resolve("run.json").toFile(), broken);

        FileRunStore reloaded = new FileRunStore(directory, mapper);

        assertTrue(reloaded.findById(legacyBrokenId).isEmpty());
        assertEquals(4, reloaded.findAll().size());

        for (String id : List.of(queuedId, runningId)) {
            SimRunRecord recovered = reloaded.findById(id).orElseThrow();
            assertEquals(SimRunRecord.STATUS_FAILED, recovered.status());
            assertEquals(FileRunStore.INTERRUPTED_ERROR, recovered.error());
            assertTrue(recovered.kpis().isEmpty());
            assertNull(recovered.aggregate());
            assertTrue(recovered.eventLogRefs().isEmpty());
            // persisted recovery: a second restart keeps FAILED and the same error
            SimRunRecord onDisk = mapper.readValue(directory.resolve(id).resolve("run.json").toFile(), SimRunRecord.class);
            assertEquals(recovered, onDisk);
        }
        FileRunStore secondReload = new FileRunStore(directory, mapper);
        assertEquals(SimRunRecord.STATUS_FAILED, secondReload.findById(queuedId).orElseThrow().status());
        assertEquals(FileRunStore.INTERRUPTED_ERROR, secondReload.findById(runningId).orElseThrow().error());

        // existing FAILED and COMPLETED records are preserved as-is
        SimRunRecord failed = reloaded.findById(failedId).orElseThrow();
        assertEquals(SimRunRecord.STATUS_FAILED, failed.status());
        assertEquals("original failure", failed.error());
        assertEquals(completed, reloaded.findById(completedId).orElseThrow());
        assertTrue(reloaded.eventLogFile(completedId, 1).isPresent());
    }
}
