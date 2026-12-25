package com.virtualpath.sim.snapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.virtualpath.sim.scenario.ScenarioPatterns;

/**
 * File-backed {@link SnapshotStore}.
 *
 * <p>Layout under {@code sim.storage.snapshot-dir} (env {@code SIM_SNAPSHOT_DIR}, default
 * {@code ./data/snapshots}): {@code <snapshot-dir>/<scenarioId>/<snapshotId>.json}, one
 * pretty-printed JSON document per snapshot. Documents are cached in memory, reloaded on startup
 * and only ever created (there is no update or delete operation).</p>
 */
@Component
public class FileSnapshotStore implements SnapshotStore {

    private static final Logger log = LoggerFactory.getLogger(FileSnapshotStore.class);
    private static final Pattern SNAPSHOT_ID = Pattern.compile("^snp_[A-Za-z0-9]+$");
    private static final String FILE_SUFFIX = ".json";

    private static final Comparator<SnapshotRecord> NEWEST_FIRST = (a, b) -> {
        int byCreatedAt = compareDescending(a.createdAt(), b.createdAt());
        if (byCreatedAt != 0) {
            return byCreatedAt;
        }
        return compareDescending(a.snapshotId(), b.snapshotId());
    };

    private final Path directory;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, SnapshotRecord> snapshots = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public FileSnapshotStore(
            @Value("${sim.storage.snapshot-dir:./data/snapshots}") String snapshotDirectory,
            ObjectMapper objectMapper) {
        this(Path.of(snapshotDirectory), objectMapper);
    }

    public FileSnapshotStore(Path directory, ObjectMapper objectMapper) {
        this.directory = directory.toAbsolutePath().normalize();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (Files.isDirectory(this.directory)) {
            loadExisting();
        }
    }

    @Override
    public String newSnapshotId() {
        byte[] bytes = new byte[8];
        random.nextBytes(bytes);
        return "snp_" + HexFormat.of().formatHex(bytes);
    }

    @Override
    public SnapshotRecord create(SnapshotRecord record) {
        Objects.requireNonNull(record, "record");
        synchronized (writeLock) {
            String scenarioId = record.scenarioId();
            String snapshotId = record.snapshotId();
            if (scenarioId == null || !scenarioId.matches(ScenarioPatterns.SCENARIO_ID_REGEX)) {
                throw new SnapshotStorageException("Invalid scenarioId '" + scenarioId + "' for snapshot storage.", null);
            }
            if (snapshotId == null || !SNAPSHOT_ID.matcher(snapshotId).matches()) {
                throw new SnapshotStorageException("Invalid snapshotId '" + snapshotId + "'.", null);
            }
            if (snapshots.containsKey(snapshotId)) {
                throw new SnapshotStorageException("Snapshot '" + snapshotId + "' already exists.", null);
            }
            Path scenarioDir = directory.resolve(scenarioId);
            Path target = scenarioDir.resolve(snapshotId + FILE_SUFFIX);
            Path temp = null;
            try {
                Files.createDirectories(scenarioDir);
                temp = Files.createTempFile(scenarioDir, snapshotId + "-", ".tmp");
                objectMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), record);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                temp = null;
                snapshots.put(snapshotId, record);
                return record;
            } catch (IOException ex) {
                throw new SnapshotStorageException(
                        "Failed to persist snapshot '" + snapshotId + "' to " + target + ".", ex);
            } finally {
                if (temp != null) {
                    try {
                        Files.deleteIfExists(temp);
                    } catch (IOException cleanupFailure) {
                        log.warn("Could not delete temporary snapshot file {}: {}", temp, cleanupFailure.getMessage());
                    }
                }
            }
        }
    }

    @Override
    public Optional<SnapshotRecord> findById(String snapshotId) {
        if (snapshotId == null || !SNAPSHOT_ID.matcher(snapshotId).matches()) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshots.get(snapshotId));
    }

    @Override
    public List<SnapshotRecord> findByScenarioId(String scenarioId) {
        if (scenarioId == null) {
            return List.of();
        }
        return snapshots.values().stream()
                .filter(snapshot -> scenarioId.equals(snapshot.scenarioId()))
                .sorted(NEWEST_FIRST)
                .toList();
    }

    @Override
    public Path getDirectory() {
        return directory;
    }

    // ------------------------------------------------------------------ internals

    private void loadExisting() {
        try (Stream<Path> scenarioDirs = Files.list(directory)) {
            List<Path> directories = scenarioDirs
                    .filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path scenarioDir : directories) {
                loadScenarioDirectory(scenarioDir);
            }
            if (!snapshots.isEmpty()) {
                log.info("Loaded {} snapshot(s) from {}", snapshots.size(), directory);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot scan snapshot storage directory " + directory, ex);
        }
    }

    private void loadScenarioDirectory(Path scenarioDir) {
        String expectedScenarioId = scenarioDir.getFileName().toString();
        try (Stream<Path> files = Files.list(scenarioDir)) {
            List<Path> documents = files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(FILE_SUFFIX))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path document : documents) {
                loadDocument(document, expectedScenarioId);
            }
        } catch (IOException ex) {
            log.warn("Skipping snapshot directory {}: {}", scenarioDir, ex.getMessage());
        }
    }

    private void loadDocument(Path document, String expectedScenarioId) {
        String fileName = document.getFileName().toString();
        String expectedSnapshotId = fileName.substring(0, fileName.length() - FILE_SUFFIX.length());
        try {
            SnapshotRecord record = objectMapper.readValue(document.toFile(), SnapshotRecord.class);
            if (!expectedScenarioId.equals(record.scenarioId())) {
                log.warn("Skipping {}: directory does not match scenarioId '{}'", document, record.scenarioId());
                return;
            }
            if (!expectedSnapshotId.equals(record.snapshotId())) {
                log.warn("Skipping {}: file name does not match snapshotId '{}'", document, record.snapshotId());
                return;
            }
            if (record.scenario() == null) {
                log.warn("Skipping {}: snapshot has no scenario document", document);
                return;
            }
            snapshots.put(record.snapshotId(), record);
        } catch (IOException | RuntimeException ex) {
            log.warn("Skipping unreadable snapshot document {}: {}", document, ex.getMessage());
        }
    }

    private static int compareDescending(String a, String b) {
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        return b.compareTo(a);
    }
}
