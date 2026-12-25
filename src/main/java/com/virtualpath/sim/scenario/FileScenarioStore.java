package com.virtualpath.sim.scenario;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * File-backed {@link ScenarioStore} writing one pretty-printed JSON document per scenario to
 * {@code <scenario-dir>/<scenarioId>.json} (default {@code ./data/scenarios}, configurable via
 * {@code sim.storage.scenario-dir}).
 *
 * <p>Documents are cached in a {@link ConcurrentHashMap} and every write goes through a
 * temporary file in the same directory followed by an atomic move, so readers never observe a
 * partially written scenario. Existing documents are loaded when the store is created.</p>
 */
@Component
public class FileScenarioStore implements ScenarioStore {

    private static final Logger log = LoggerFactory.getLogger(FileScenarioStore.class);
    private static final String FILE_SUFFIX = ".json";

    private final Path directory;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, Scenario> scenarios = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();

    @Autowired
    public FileScenarioStore(
            @Value("${sim.storage.scenario-dir:./data/scenarios}") String scenarioDirectory,
            ObjectMapper objectMapper) {
        this(Path.of(scenarioDirectory), objectMapper);
    }

    public FileScenarioStore(Path directory, ObjectMapper objectMapper) {
        this.directory = directory.toAbsolutePath().normalize();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (Files.isDirectory(this.directory)) {
            loadExisting();
        }
    }

    @Override
    public Scenario create(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        String scenarioId = scenario.scenarioId();
        synchronized (writeLock) {
            if (scenarios.containsKey(scenarioId)) {
                throw new ScenarioAlreadyExistsException(scenarioId);
            }
            writeAtomically(scenario);
            scenarios.put(scenarioId, scenario);
            return scenario;
        }
    }

    @Override
    public Scenario update(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        String scenarioId = scenario.scenarioId();
        synchronized (writeLock) {
            if (!scenarios.containsKey(scenarioId)) {
                throw new ScenarioNotFoundException(scenarioId);
            }
            writeAtomically(scenario);
            scenarios.put(scenarioId, scenario);
            return scenario;
        }
    }

    @Override
    public Optional<Scenario> findById(String scenarioId) {
        return scenarioId == null ? Optional.empty() : Optional.ofNullable(scenarios.get(scenarioId));
    }

    @Override
    public List<Scenario> findAll() {
        return scenarios.values().stream()
                .sorted(Comparator.comparing(Scenario::scenarioId))
                .toList();
    }

    @Override
    public boolean existsById(String scenarioId) {
        return scenarioId != null && scenarios.containsKey(scenarioId);
    }

    /** Directory holding the scenario documents (absolute, normalized). */
    public Path getDirectory() {
        return directory;
    }

    private void loadExisting() {
        try (Stream<Path> files = Files.list(directory)) {
            List<Path> documents = files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(FILE_SUFFIX))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path document : documents) {
                loadDocument(document);
            }
            if (!scenarios.isEmpty()) {
                log.info("Loaded {} scenario(s) from {}", scenarios.size(), directory);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot scan scenario storage directory " + directory, ex);
        }
    }

    private void loadDocument(Path document) {
        String fileName = document.getFileName().toString();
        String expectedId = fileName.substring(0, fileName.length() - FILE_SUFFIX.length());
        try {
            Scenario scenario = objectMapper.readValue(document.toFile(), Scenario.class);
            if (!expectedId.equals(scenario.scenarioId())) {
                log.warn("Skipping {}: file name does not match scenarioId '{}'", document, scenario.scenarioId());
                return;
            }
            scenarios.put(scenario.scenarioId(), scenario);
        } catch (IOException | RuntimeException ex) {
            log.warn("Skipping unreadable scenario document {}: {}", document, ex.getMessage());
        }
    }

    private void writeAtomically(Scenario scenario) {
        Path target = resolvePath(scenario.scenarioId());
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, scenario.scenarioId() + "-", ".tmp");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), scenario);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
        } catch (IOException ex) {
            throw new ScenarioStorageException(
                    "Failed to persist scenario '" + scenario.scenarioId() + "' to " + target + ".", ex);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException cleanupFailure) {
                    log.warn("Could not delete temporary scenario file {}: {}", temp, cleanupFailure.getMessage());
                }
            }
        }
    }

    private Path resolvePath(String scenarioId) {
        if (scenarioId == null || !scenarioId.matches(ScenarioPatterns.SCENARIO_ID_REGEX)) {
            throw new IllegalArgumentException("Invalid scenarioId for storage: " + scenarioId);
        }
        return directory.resolve(scenarioId + FILE_SUFFIX);
    }
}
