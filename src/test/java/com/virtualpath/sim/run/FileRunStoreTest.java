package com.virtualpath.sim.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.des.DesKernel;
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimEventJson;
import com.virtualpath.sim.des.SimKpi;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.support.ScenarioTestFiles;

class FileRunStoreTest {

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    private static List<SimKpi> kpis(Scenario scenario, SimulationDetail detail, int... seeds) {
        DesKernel kernel = new DesKernel();
        List<SimKpi> kpis = new ArrayList<>();
        for (int seed : seeds) {
            kpis.add(kernel.run(scenario, seed, detail).kpi());
        }
        return kpis;
    }

    private static SimRunRecord record(String runId, String scenarioId, String createdAt, SimulationDetail detail,
            List<SimKpi> kpis, List<EventLogRef> refs) {
        return new SimRunRecord(runId, scenarioId, SimRunRecord.STATUS_COMPLETED, createdAt, detail,
                kpis.stream().map(SimKpi::seed).toList(), kpis, KpiAggregator.aggregate(kpis), refs);
    }

    private static Map<Integer, List<SimEvent>> events(Scenario scenario, int... seeds) {
        DesKernel kernel = new DesKernel();
        Map<Integer, List<SimEvent>> events = new LinkedHashMap<>();
        for (int seed : seeds) {
            events.put(seed, kernel.run(scenario, seed, SimulationDetail.standard).events());
        }
        return events;
    }

    private SimRunRecord sampleRun(String runId, String createdAt, Scenario scenario, int... seeds) {
        List<SimKpi> kpis = kpis(scenario, SimulationDetail.standard, seeds);
        List<EventLogRef> refs = new ArrayList<>();
        for (SimKpi kpi : kpis) {
            refs.add(new EventLogRef(kpi.seed(), kpi.eventCount(), "events-" + kpi.seed() + ".ndjson",
                    "/api/v1/sim-runs/" + runId + "/events?seed=" + kpi.seed()));
        }
        return record(runId, scenario.scenarioId(), createdAt, SimulationDetail.standard, kpis, refs);
    }

    @Test
    void createPersistsRunRecordAndNdjsonEventLogs(@TempDir Path directory) throws Exception {
        Scenario scenario = ScenarioTestFiles.toScenario(
                ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_inspection_line"));
        SimRunRecord record = sampleRun("run_00000000000000aa", "2026-12-25T10:00:00.000Z", scenario, 1, 2);
        Map<Integer, List<SimEvent>> events = events(scenario, 1, 2);

        FileRunStore store = new FileRunStore(directory, mapper);
        assertEquals(record, store.create(record, events));

        Path runDir = directory.resolve("run_00000000000000aa");
        Path runFile = runDir.resolve("run.json");
        Path events1 = runDir.resolve("events-1.ndjson");
        Path events2 = runDir.resolve("events-2.ndjson");
        assertTrue(Files.isRegularFile(runFile));
        assertTrue(Files.isRegularFile(events1));
        assertTrue(Files.isRegularFile(events2));
        try (Stream<Path> files = Files.list(runDir)) {
            assertEquals(List.of("events-1.ndjson", "events-2.ndjson", "run.json"),
                    files.map(p -> p.getFileName().toString()).sorted().toList());
        }

        // run.json round-trips through the strict mapper
        SimRunRecord fromDisk = mapper.readValue(runFile.toFile(), SimRunRecord.class);
        assertEquals(record, fromDisk);
        assertTrue(Files.readString(runFile).contains("\n"), "run.json should be pretty-printed");

        // NDJSON files contain exactly the serialized events, one per line
        List<String> expectedLines = events.get(1).stream().map(SimEventJson::toLine).toList();
        List<String> actualLines = Files.readAllLines(events1, StandardCharsets.UTF_8);
        assertEquals(expectedLines, actualLines);
        assertEquals(record.kpis().get(0).eventCount(), actualLines.size());
        assertEquals(record.eventLogRefs().get(0).events(), actualLines.size());
        assertTrue(Files.readString(events1).endsWith("\n"));
        assertEquals(record.kpis().get(1).eventCount(),
                Files.readAllLines(events2, StandardCharsets.UTF_8).size());

        // in-memory lookups
        assertEquals(Optional.of(record), store.findById(record.runId()));
        assertEquals(Optional.of(events1), store.eventLogFile(record.runId(), 1));
        assertEquals(Optional.of(events2), store.eventLogFile(record.runId(), 2));
    }

    @Test
    void findByIdRejectsMalformedAndUnknownIds(@TempDir Path directory) {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-palletizing.json"));
        FileRunStore store = new FileRunStore(directory, mapper);
        SimRunRecord record = sampleRun("run_0000000000000001", "2026-12-25T10:00:00.000Z", scenario, 11);
        store.create(record, events(scenario, 11));

        assertTrue(store.findById("run_unknown").isEmpty());
        assertTrue(store.findById("run_").isEmpty());
        assertTrue(store.findById("../run_0000000000000001").isEmpty());
        assertTrue(store.findById(null).isEmpty());
        assertTrue(store.findById("scn_inspection_line").isEmpty());
        assertTrue(store.eventLogFile("run_0000000000000001", 99).isEmpty());
        assertTrue(store.eventLogFile("run_unknown", 11).isEmpty());
    }

    @Test
    void runsAreListedNewestFirstAndFilteredByScenario(@TempDir Path directory) {
        Scenario inspection = ScenarioTestFiles.toScenario(
                ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_inspection_line"));
        Scenario machining = ScenarioTestFiles.toScenario(
                ScenarioTestFiles.exampleWithId("scenario-machining.json", "scn_machining_cell"));
        FileRunStore store = new FileRunStore(directory, mapper);
        SimRunRecord older = sampleRun("run_aaaaaaaaaaaaaaaa", "2026-12-25T10:00:00.000Z", inspection, 1);
        SimRunRecord newer = sampleRun("run_bbbbbbbbbbbbbbbb", "2026-12-25T10:00:01.000Z", machining, 101);
        SimRunRecord tieA = sampleRun("run_cccccccccccccccc", "2026-12-25T10:00:01.000Z", inspection, 2);
        SimRunRecord tieB = sampleRun("run_dddddddddddddddd", "2026-12-25T10:00:01.000Z", machining, 102);
        // insert in non-sorted order
        store.create(older, events(inspection, 1));
        store.create(tieA, events(inspection, 2));
        store.create(newer, events(machining, 101));
        store.create(tieB, events(machining, 102));

        // newest first; same createdAt -> runId descending (d > c > b > a)
        assertEquals(List.of(tieB.runId(), tieA.runId(), newer.runId(), older.runId()),
                store.findAll().stream().map(SimRunRecord::runId).toList());
        assertEquals(List.of(tieB.runId(), newer.runId()),
                store.findByScenarioId("scn_machining_cell").stream().map(SimRunRecord::runId).toList());
        assertEquals(List.of(tieA.runId(), older.runId()),
                store.findByScenarioId("scn_inspection_line").stream().map(SimRunRecord::runId).toList());
        assertTrue(store.findByScenarioId("scn_unknown").isEmpty());
    }

    @Test
    void runsAreReloadedFromDiskAndBrokenEntriesAreSkipped(@TempDir Path directory) throws Exception {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-palletizing.json"));
        FileRunStore first = new FileRunStore(directory, mapper);
        SimRunRecord good = sampleRun("run_00000000000000b1", "2026-12-25T10:00:00.000Z", scenario, 11, 12);
        first.create(good, events(scenario, 11, 12));

        // corrupt run.json
        Path corruptDir = directory.resolve("run_00000000000000b2");
        Files.createDirectories(corruptDir);
        Files.writeString(corruptDir.resolve("run.json"), "{ not valid json");
        // directory name does not match runId
        Path mismatchDir = directory.resolve("run_00000000000000b3");
        Files.createDirectories(mismatchDir);
        Files.copy(directory.resolve("run_00000000000000b1").resolve("run.json"), mismatchDir.resolve("run.json"));
        // directory without run.json
        Files.createDirectories(directory.resolve("run_00000000000000b4"));
        // plain file in the run directory is ignored
        Files.writeString(directory.resolve("notes.txt"), "ignore me");

        FileRunStore reloaded = new FileRunStore(directory, mapper);
        assertEquals(List.of(good), reloaded.findAll());
        assertEquals(Optional.of(good), reloaded.findById(good.runId()));
        assertEquals(Optional.of(directory.resolve(good.runId()).resolve("events-12.ndjson")),
                reloaded.eventLogFile(good.runId(), 12));
        assertTrue(reloaded.findById("run_00000000000000b2").isEmpty());
        assertTrue(reloaded.findById("run_00000000000000b3").isEmpty());

        // startup with a non-existent directory does not create it
        Path missing = directory.resolve("does-not-exist");
        FileRunStore empty = new FileRunStore(missing, mapper);
        assertTrue(empty.findAll().isEmpty());
        assertFalse(Files.exists(missing));
    }

    @Test
    void createRejectsDuplicatesInvalidIdsAndMissingEventLogs(@TempDir Path directory) {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-palletizing.json"));
        FileRunStore store = new FileRunStore(directory, mapper);
        SimRunRecord record = sampleRun("run_00000000000000c1", "2026-12-25T10:00:00.000Z", scenario, 11);
        store.create(record, events(scenario, 11));

        RunStorageException duplicate = assertThrows(RunStorageException.class,
                () -> store.create(record, events(scenario, 11)));
        assertTrue(duplicate.getMessage().contains("already exists"));

        SimRunRecord badId = sampleRun("bad-id", "2026-12-25T10:00:00.000Z", scenario, 11);
        assertThrows(RunStorageException.class, () -> store.create(badId, events(scenario, 11)));

        SimRunRecord traversal = sampleRun("run_../escape", "2026-12-25T10:00:00.000Z", scenario, 11);
        assertThrows(RunStorageException.class, () -> store.create(traversal, events(scenario, 11)));

        // missing event list for one seed -> fails and leaves no partial run directory behind
        SimRunRecord missingEvents = sampleRun("run_00000000000000c2", "2026-12-25T10:00:00.000Z", scenario, 11, 12);
        Map<Integer, List<SimEvent>> partial = new LinkedHashMap<>();
        partial.put(11, events(scenario, 11).get(11));
        assertThrows(RunStorageException.class, () -> store.create(missingEvents, partial));
        assertFalse(Files.exists(directory.resolve("run_00000000000000c2")));
        assertTrue(store.findById("run_00000000000000c2").isEmpty());
        assertEquals(1, store.findAll().size());
    }

    @Test
    void newRunIdsFollowTheContractFormat(@TempDir Path directory) {
        FileRunStore store = new FileRunStore(directory, mapper);
        String first = store.newRunId();
        String second = store.newRunId();
        assertTrue(first.matches("^run_[0-9a-f]{16}$"), first);
        assertTrue(second.matches("^run_[0-9a-f]{16}$"), second);
        assertFalse(first.equals(second));
        assertNotNull(store.getDirectory());
    }
}
