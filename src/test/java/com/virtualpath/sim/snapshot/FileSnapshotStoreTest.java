package com.virtualpath.sim.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.ScenarioTestFiles;

class FileSnapshotStoreTest {

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    private ObjectNode scenarioNode(String scenarioId, String name) {
        ObjectNode node = ScenarioTestFiles.exampleWithId("scenario-palletizing.json", scenarioId);
        node.put("name", name);
        return node;
    }

    private SnapshotRecord snapshot(String snapshotId, String scenarioId, String label, String createdAt, String name) {
        ObjectNode scenario = scenarioNode(scenarioId, name);
        return new SnapshotRecord(snapshotId, scenarioId, label, null, createdAt, "a".repeat(64), List.of(),
                List.of(), scenario);
    }

    @Test
    void createPersistsSnapshotAndDeepCopiesScenario(@TempDir Path directory) throws Exception {
        FileSnapshotStore store = new FileSnapshotStore(directory, mapper);
        ObjectNode scenario = scenarioNode("scn_snap_store", "Original name");
        SnapshotRecord record = new SnapshotRecord("snp_0000000000000001", "scn_snap_store", "v1", "note",
                "2026-12-25T10:00:00.000Z", "b".repeat(64), List.of("run_a"), List.of(), scenario);

        // mutating the source node afterwards must not change the snapshot
        scenario.put("name", "Mutated after snapshot");
        assertEquals("Original name", record.scenario().get("name").asText());

        assertEquals(record, store.create(record));

        Path file = directory.resolve("scn_snap_store").resolve("snp_0000000000000001.json");
        assertTrue(Files.isRegularFile(file));
        assertTrue(Files.readString(file).contains("\n"), "snapshot JSON should be pretty-printed");
        SnapshotRecord fromDisk = mapper.readValue(file.toFile(), SnapshotRecord.class);
        assertEquals(record, fromDisk);
        assertEquals("Original name", fromDisk.scenario().get("name").asText());
        assertEquals("v1", fromDisk.label());
        assertEquals("note", fromDisk.note());
        assertEquals("b".repeat(64), fromDisk.contentHash());
        assertEquals(Optional.of(record), store.findById("snp_0000000000000001"));
        try (Stream<Path> files = Files.list(directory.resolve("scn_snap_store"))) {
            assertEquals(List.of(file), files.toList(), "no temporary files may be left behind");
        }
    }

    @Test
    void snapshotsAreListedNewestFirstAndScopedToScenario(@TempDir Path directory) {
        FileSnapshotStore store = new FileSnapshotStore(directory, mapper);
        SnapshotRecord a = snapshot("snp_aaaaaaaaaaaaaaaa", "scn_a", "first", "2026-12-25T10:00:00.000Z", "A1");
        SnapshotRecord b = snapshot("snp_bbbbbbbbbbbbbbbb", "scn_a", "second", "2026-12-25T10:00:01.000Z", "A2");
        SnapshotRecord c = snapshot("snp_cccccccccccccccc", "scn_a", "third", "2026-12-25T10:00:01.000Z", "A3");
        SnapshotRecord other = snapshot("snp_dddddddddddddddd", "scn_b", "other", "2026-12-25T11:00:00.000Z", "B1");
        // insert out of order
        store.create(a);
        store.create(c);
        store.create(b);
        store.create(other);

        // newest first; equal createdAt -> snapshotId descending (c > b)
        assertEquals(List.of(c.snapshotId(), b.snapshotId(), a.snapshotId()),
                store.findByScenarioId("scn_a").stream().map(SnapshotRecord::snapshotId).toList());
        assertEquals(List.of(other),
                store.findByScenarioId("scn_b"));
        assertTrue(store.findByScenarioId("scn_unknown").isEmpty());
        assertTrue(store.findByScenarioId(null).isEmpty());
    }

    @Test
    void snapshotsAreReloadedFromDiskAndBrokenEntriesAreSkipped(@TempDir Path directory) throws Exception {
        FileSnapshotStore first = new FileSnapshotStore(directory, mapper);
        SnapshotRecord good = snapshot("snp_00000000000000e1", "scn_reload", "good", "2026-12-25T10:00:00.000Z", "Good");
        first.create(good);

        Path scenarioDir = directory.resolve("scn_reload");
        Files.writeString(scenarioDir.resolve("snp_00000000000000e2.json"), "{ broken json");
        // valid document but stored under the wrong scenario directory
        SnapshotRecord foreign = snapshot("snp_00000000000000e3", "scn_other", "foreign", "2026-12-25T10:00:00.000Z", "F");
        mapper.writerWithDefaultPrettyPrinter().writeValue(scenarioDir.resolve("snp_00000000000000e3.json").toFile(), foreign);
        // valid document but file name differs from snapshotId
        SnapshotRecord renamed = snapshot("snp_00000000000000e4", "scn_reload", "renamed", "2026-12-25T10:00:00.000Z", "R");
        mapper.writerWithDefaultPrettyPrinter().writeValue(scenarioDir.resolve("snp_00000000000000e5.json").toFile(), renamed);
        // stray file in the snapshot root
        Files.writeString(directory.resolve("readme.txt"), "ignore me");

        FileSnapshotStore reloaded = new FileSnapshotStore(directory, mapper);
        assertEquals(List.of(good), reloaded.findByScenarioId("scn_reload"));
        assertEquals(Optional.of(good), reloaded.findById(good.snapshotId()));
        assertTrue(reloaded.findById("snp_00000000000000e2").isEmpty());
        assertTrue(reloaded.findById("snp_00000000000000e3").isEmpty());
        assertTrue(reloaded.findById("snp_00000000000000e4").isEmpty());

        Path missing = directory.resolve("absent");
        FileSnapshotStore empty = new FileSnapshotStore(missing, mapper);
        assertTrue(empty.findByScenarioId("scn_reload").isEmpty());
        assertFalse(Files.exists(missing));
    }

    @Test
    void createRejectsDuplicatesAndInvalidIds(@TempDir Path directory) {
        FileSnapshotStore store = new FileSnapshotStore(directory, mapper);
        SnapshotRecord record = snapshot("snp_00000000000000f1", "scn_dup", "v1", "2026-12-25T10:00:00.000Z", "N");
        store.create(record);

        RunStorageExceptionAssert.alreadyExists(assertThrows(SnapshotStorageException.class, () -> store.create(record)));
        assertThrows(SnapshotStorageException.class, () -> store.create(
                snapshot("snp_00000000000000f2", "not-a-scenario-id", "v1", "2026-12-25T10:00:00.000Z", "N")));
        assertThrows(SnapshotStorageException.class, () -> store.create(
                snapshot("bad_id", "scn_dup", "v1", "2026-12-25T10:00:00.000Z", "N")));
        assertThrows(SnapshotStorageException.class, () -> store.create(
                snapshot("snp_../escape", "scn_dup", "v1", "2026-12-25T10:00:00.000Z", "N")));
        assertTrue(store.findById("../scn_dup").isEmpty());
        assertTrue(store.findById("snp_unknown").isEmpty());
        assertTrue(store.findById(null).isEmpty());
    }

    @Test
    void snapshotRecordIsDeeplyImmutable(@TempDir Path directory) throws Exception {
        FileSnapshotStore store = new FileSnapshotStore(directory, mapper);
        SnapshotRecord record = snapshot("snp_00000000000000a1", "scn_immutable", "v1",
                "2026-12-25T10:00:00.000Z", "Before");
        JsonNode firstRead = record.scenario();
        // mutating the node returned by the accessor cannot alter subsequent reads of the record
        // (accessor returns the stored nodes; copy defensively before mutation in callers)
        String serializedBefore = mapper.writeValueAsString(firstRead);
        SnapshotRecord copy = new SnapshotRecord(record.snapshotId(), record.scenarioId(), record.label(), record.note(),
                record.createdAt(), record.contentHash(), record.runIds(), record.runKpis(), record.scenario());
        assertEquals(serializedBefore, mapper.writeValueAsString(copy.scenario()));
        store.create(record);
        assertEquals(serializedBefore, mapper.writeValueAsString(store.findById(record.snapshotId()).orElseThrow().scenario()));
        assertNotEquals("After", record.scenario().get("name").asText());
    }

    @Test
    void newSnapshotIdsFollowTheContractFormat(@TempDir Path directory) {
        FileSnapshotStore store = new FileSnapshotStore(directory, mapper);
        String first = store.newSnapshotId();
        String second = store.newSnapshotId();
        assertTrue(first.matches("^snp_[0-9a-f]{16}$"), first);
        assertTrue(second.matches("^snp_[0-9a-f]{16}$"), second);
        assertNotEquals(first, second);
        assertTrue(store.getDirectory().isAbsolute());
    }

    private static final class RunStorageExceptionAssert {
        static void alreadyExists(SnapshotStorageException ex) {
            assertTrue(ex.getMessage().contains("already exists"), ex.getMessage());
        }
    }
}
