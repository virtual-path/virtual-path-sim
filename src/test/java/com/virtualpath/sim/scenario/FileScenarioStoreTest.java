package com.virtualpath.sim.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.ScenarioTestFiles;

class FileScenarioStoreTest {

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    private static Scenario inspection(String scenarioId) {
        return ScenarioTestFiles.toScenario(
                ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", scenarioId));
    }

    private static List<String> ids(List<Scenario> scenarios) {
        return scenarios.stream().map(Scenario::scenarioId).toList();
    }

    @Test
    void createPersistsPrettyJsonAndCachesScenario(@TempDir Path directory) throws Exception {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        Scenario scenario = inspection("scn_store_create");

        assertEquals(scenario, store.create(scenario));
        assertEquals(Optional.of(scenario), store.findById("scn_store_create"));
        assertTrue(store.existsById("scn_store_create"));

        Path file = directory.resolve("scn_store_create.json");
        assertTrue(Files.isRegularFile(file));
        Scenario fromDisk = mapper.readValue(file.toFile(), Scenario.class);
        assertEquals(scenario, fromDisk);
        assertTrue(Files.readString(file).contains("\n"), "stored JSON should be pretty-printed");

        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(List.of(file), files.toList(), "no temporary files may be left behind");
        }
    }

    @Test
    void storageDirectoryIsCreatedOnFirstWrite(@TempDir Path parent) throws Exception {
        Path directory = parent.resolve("nested").resolve("scenarios");
        FileScenarioStore store = new FileScenarioStore(directory, mapper);

        assertFalse(Files.exists(directory), "startup must not create the scenario directory");
        assertTrue(store.findAll().isEmpty());

        store.create(inspection("scn_first_write"));
        assertTrue(Files.isDirectory(directory));
        assertEquals(Optional.of(inspection("scn_first_write")), store.findById("scn_first_write"));
        assertTrue(Files.isRegularFile(directory.resolve("scn_first_write.json")));
    }

    @Test
    void createRejectsDuplicateScenarioId(@TempDir Path directory) {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        store.create(inspection("scn_dup"));

        ScenarioAlreadyExistsException ex = assertThrows(ScenarioAlreadyExistsException.class,
                () -> store.create(inspection("scn_dup")));
        assertEquals("scn_dup", ex.getScenarioId());
        assertEquals("Scenario 'scn_dup' already exists.", ex.getMessage());
    }

    @Test
    void updateReplacesStoredScenarioAndFile(@TempDir Path directory) throws Exception {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        store.create(inspection("scn_update"));

        ObjectNode node = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_update");
        node.put("name", "Updated inspection line");
        Scenario updated = ScenarioTestFiles.toScenario(node);

        assertEquals(updated, store.update(updated));
        assertEquals("Updated inspection line", store.findById("scn_update").orElseThrow().name());
        Scenario fromDisk = mapper.readValue(directory.resolve("scn_update.json").toFile(), Scenario.class);
        assertEquals("Updated inspection line", fromDisk.name());
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void updateRejectsUnknownScenario(@TempDir Path directory) {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);

        ScenarioNotFoundException ex = assertThrows(ScenarioNotFoundException.class,
                () -> store.update(inspection("scn_missing")));
        assertEquals("scn_missing", ex.getScenarioId());
        assertEquals("Scenario 'scn_missing' was not found.", ex.getMessage());
        assertFalse(Files.exists(directory.resolve("scn_missing.json")));
    }

    @Test
    void findAllIsSortedByScenarioId(@TempDir Path directory) {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        store.create(inspection("scn_b"));
        store.create(inspection("scn_a"));
        store.create(inspection("scn_c"));

        assertEquals(List.of("scn_a", "scn_b", "scn_c"), ids(store.findAll()));
        assertTrue(store.findById("scn_unknown").isEmpty());
        assertFalse(store.existsById("scn_unknown"));
    }

    @Test
    void existingDocumentsAreLoadedOnStartupAndBrokenFilesAreSkipped(@TempDir Path directory) throws Exception {
        FileScenarioStore first = new FileScenarioStore(directory, mapper);
        first.create(inspection("scn_persisted"));
        first.create(inspection("scn_persisted_2"));
        Files.writeString(directory.resolve("scn_corrupt.json"), "{ not valid json");
        Files.writeString(directory.resolve("scn_mismatch.json"),
                mapper.writeValueAsString(inspection("scn_other")));

        FileScenarioStore reloaded = new FileScenarioStore(directory, mapper);

        assertEquals(List.of("scn_persisted", "scn_persisted_2"), ids(reloaded.findAll()));
        assertEquals(first.findById("scn_persisted"), reloaded.findById("scn_persisted"));
        assertTrue(reloaded.findById("scn_mismatch").isEmpty());
        assertTrue(reloaded.findById("scn_corrupt").isEmpty());
    }

    @Test
    void concurrentCreatesOfSameIdYieldExactlyOneWinner(@TempDir Path directory) throws Exception {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        store.create(inspection("scn_race"));
                        return true;
                    } catch (ScenarioAlreadyExistsException ex) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(20, TimeUnit.SECONDS)) {
                    winners++;
                }
            }
            assertEquals(1, winners);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, store.findAll().size());
        assertEquals(Optional.of(inspection("scn_race")), store.findById("scn_race"));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void concurrentCreatesOfDistinctIdsAllPersist(@TempDir Path directory) throws Exception {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> store.create(inspection("scn_worker_" + index)).scenarioId()));
            }
            Set<String> created = new HashSet<>();
            for (Future<String> future : futures) {
                created.add(future.get(20, TimeUnit.SECONDS));
            }
            assertEquals(threads, created.size());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(threads, store.findAll().size());
        FileScenarioStore reloaded = new FileScenarioStore(directory, mapper);
        assertEquals(threads, reloaded.findAll().size());
    }

    @Test
    void readsAndWritesAreThreadSafeAcrossMixedOperations(@TempDir Path directory) throws Exception {
        FileScenarioStore store = new FileScenarioStore(directory, mapper);
        store.create(inspection("scn_shared"));
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    int reads = 0;
                    for (int round = 0; round < 10; round++) {
                        if (store.findById("scn_shared").isPresent()) {
                            reads++;
                        }
                        store.findAll();
                    }
                    ObjectNode node = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", "scn_shared");
                    node.put("name", "Shared #" + index);
                    store.update(ScenarioTestFiles.toScenario(node));
                    return reads;
                }));
            }
            for (Future<Integer> future : futures) {
                assertEquals(10, future.get(20, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        Scenario finalState = mapper.readValue(directory.resolve("scn_shared.json").toFile(), Scenario.class);
        assertEquals(store.findById("scn_shared").orElseThrow(), finalState);
        assertTrue(finalState.name().startsWith("Shared #"));
    }
}
