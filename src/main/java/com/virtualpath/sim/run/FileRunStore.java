package com.virtualpath.sim.run;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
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
import com.virtualpath.sim.des.SimEvent;
import com.virtualpath.sim.des.SimEventJson;

/**
 * File-backed {@link RunStore}.
 *
 * <p>Layout under {@code sim.storage.run-dir} (env {@code SIM_RUN_DIR}, default {@code ./data/runs}):</p>
 * <pre>
 * &lt;run-dir&gt;/&lt;runId&gt;/run.json              pretty-printed run record (metadata + KPIs + aggregate)
 * &lt;run-dir&gt;/&lt;runId&gt;/events-&lt;seed&gt;.ndjson  SimEvent v1 NDJSON event log of one seed
 * </pre>
 *
 * <p>Event files are written before {@code run.json}; the run is published to the in-memory cache
 * only after every file has been written, and existing runs are reloaded on startup. Runs are
 * listed newest first ({@code createdAt} descending, then {@code runId} descending).</p>
 *
 * <p>Async runs are first persisted as {@code QUEUED} (without event logs), transition to
 * {@code RUNNING} and finally publish their event files plus the {@code COMPLETED} record (or a
 * {@code FAILED} record with an error message). Pending records found on startup were interrupted
 * by a restart and are marked {@code FAILED}.</p>
 */
@Component
public class FileRunStore implements RunStore {

    private static final Logger log = LoggerFactory.getLogger(FileRunStore.class);
    private static final Pattern RUN_ID = Pattern.compile("^run_[A-Za-z0-9]+$");
    private static final String RUN_FILE = "run.json";

    /** Error recorded for async runs that were persisted as {@code QUEUED}/{@code RUNNING} but never finished. */
    public static final String INTERRUPTED_ERROR = "Interrupted by service restart before completion.";

    private static final Comparator<SimRunRecord> NEWEST_FIRST = (a, b) -> {
        int byCreatedAt = compareDescending(a.createdAt(), b.createdAt());
        if (byCreatedAt != 0) {
            return byCreatedAt;
        }
        return compareDescending(a.runId(), b.runId());
    };

    private final Path directory;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, SimRunRecord> runs = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public FileRunStore(
            @Value("${sim.storage.run-dir:./data/runs}") String runDirectory,
            ObjectMapper objectMapper) {
        this(Path.of(runDirectory), objectMapper);
    }

    public FileRunStore(Path directory, ObjectMapper objectMapper) {
        this.directory = directory.toAbsolutePath().normalize();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (Files.isDirectory(this.directory)) {
            loadExisting();
        }
    }

    @Override
    public String newRunId() {
        byte[] bytes = new byte[8];
        random.nextBytes(bytes);
        return "run_" + HexFormat.of().formatHex(bytes);
    }

    @Override
    public SimRunRecord create(SimRunRecord record, Map<Integer, List<SimEvent>> eventsBySeed) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(eventsBySeed, "eventsBySeed");
        synchronized (writeLock) {
            String runId = record.runId();
            validateRunId(runId);
            Path runDir = directory.resolve(runId);
            if (runs.containsKey(runId) || Files.exists(runDir)) {
                throw new RunStorageException("Simulation run '" + runId + "' already exists.", null);
            }
            try {
                Files.createDirectories(runDir);
                for (int seed : record.seeds()) {
                    List<SimEvent> events = eventsBySeed.get(seed);
                    if (events == null) {
                        throw new RunStorageException("Missing event log for seed " + seed + " of run '" + runId + "'.", null);
                    }
                    Path eventsFile = runDir.resolve(eventsFileName(seed));
                    try (BufferedWriter writer = Files.newBufferedWriter(eventsFile, StandardCharsets.UTF_8)) {
                        SimEventJson.write(events, writer);
                    }
                }
                writeRecord(runDir, record);
                runs.put(runId, record);
                return record;
            } catch (IOException | RuntimeException ex) {
                deleteRecursively(runDir);
                if (ex instanceof RunStorageException storageException) {
                    throw storageException;
                }
                throw new RunStorageException(
                        "Failed to persist simulation run '" + runId + "' to " + runDir + ".", ex);
            }
        }
    }

    @Override
    public SimRunRecord createPending(SimRunRecord record) {
        Objects.requireNonNull(record, "record");
        synchronized (writeLock) {
            String runId = record.runId();
            validateRunId(runId);
            Path runDir = directory.resolve(runId);
            if (runs.containsKey(runId) || Files.exists(runDir)) {
                throw new RunStorageException("Simulation run '" + runId + "' already exists.", null);
            }
            try {
                Files.createDirectories(runDir);
                writeRecord(runDir, record);
                runs.put(runId, record);
                return record;
            } catch (IOException | RuntimeException ex) {
                deleteRecursively(runDir);
                if (ex instanceof RunStorageException storageException) {
                    throw storageException;
                }
                throw new RunStorageException(
                        "Failed to persist simulation run '" + runId + "' to " + runDir + ".", ex);
            }
        }
    }

    @Override
    public SimRunRecord update(SimRunRecord record) {
        Objects.requireNonNull(record, "record");
        synchronized (writeLock) {
            String runId = record.runId();
            validateRunId(runId);
            Path runDir = directory.resolve(runId);
            if (!runs.containsKey(runId) || !Files.isDirectory(runDir)) {
                throw new RunStorageException("Simulation run '" + runId + "' does not exist.", null);
            }
            try {
                writeRecord(runDir, record);
                runs.put(runId, record);
                return record;
            } catch (IOException ex) {
                throw new RunStorageException(
                        "Failed to update simulation run '" + runId + "' in " + runDir + ".", ex);
            }
        }
    }

    @Override
    public SimRunRecord complete(SimRunRecord record, Map<Integer, List<SimEvent>> eventsBySeed) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(eventsBySeed, "eventsBySeed");
        synchronized (writeLock) {
            String runId = record.runId();
            validateRunId(runId);
            Path runDir = directory.resolve(runId);
            boolean existing = runs.containsKey(runId) && Files.isDirectory(runDir);
            if (!existing) {
                // Allow publishing a finished run directly (idempotent with a preceding createPending).
                return create(record, eventsBySeed);
            }
            List<Path> written = new ArrayList<>();
            try {
                for (int seed : record.seeds()) {
                    List<SimEvent> events = eventsBySeed.get(seed);
                    if (events == null) {
                        throw new RunStorageException("Missing event log for seed " + seed + " of run '" + runId + "'.", null);
                    }
                    Path eventsFile = runDir.resolve(eventsFileName(seed));
                    try (BufferedWriter writer = Files.newBufferedWriter(eventsFile, StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                        SimEventJson.write(events, writer);
                    }
                    written.add(eventsFile);
                }
                writeRecord(runDir, record);
                runs.put(runId, record);
                return record;
            } catch (IOException | RuntimeException ex) {
                // Roll back the event files of this attempt; the previous (RUNNING) record stays published.
                for (Path path : written) {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException cleanupFailure) {
                        log.warn("Could not clean up {} after failed run completion: {}", path, cleanupFailure.getMessage());
                    }
                }
                if (ex instanceof RunStorageException storageException) {
                    throw storageException;
                }
                throw new RunStorageException(
                        "Failed to complete simulation run '" + runId + "' in " + runDir + ".", ex);
            }
        }
    }

    @Override
    public Optional<SimRunRecord> findById(String runId) {
        if (runId == null || !RUN_ID.matcher(runId).matches()) {
            return Optional.empty();
        }
        return Optional.ofNullable(runs.get(runId));
    }

    @Override
    public List<SimRunRecord> findAll() {
        return runs.values().stream().sorted(NEWEST_FIRST).toList();
    }

    @Override
    public List<SimRunRecord> findByScenarioId(String scenarioId) {
        if (scenarioId == null) {
            return List.of();
        }
        return runs.values().stream()
                .filter(run -> scenarioId.equals(run.scenarioId()))
                .sorted(NEWEST_FIRST)
                .toList();
    }

    @Override
    public Optional<Path> eventLogFile(String runId, int seed) {
        Optional<SimRunRecord> run = findById(runId);
        if (run.isEmpty() || !run.get().seeds().contains(seed)) {
            return Optional.empty();
        }
        Path file = directory.resolve(runId).resolve(eventsFileName(seed));
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    @Override
    public Path getDirectory() {
        return directory;
    }

    /** File name of the NDJSON event log for one seed. */
    public static String eventsFileName(int seed) {
        return "events-" + seed + ".ndjson";
    }

    // ------------------------------------------------------------------ internals

    private static void validateRunId(String runId) {
        if (runId == null || !RUN_ID.matcher(runId).matches()) {
            throw new RunStorageException("Invalid run id '" + runId + "'.", null);
        }
    }

    private void writeRecord(Path runDir, SimRunRecord record) throws IOException {
        Path temp = Files.createTempFile(runDir, "run-", ".tmp");
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), record);
            moveAtomically(temp, runDir.resolve(RUN_FILE));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void loadExisting() {
        try (Stream<Path> children = Files.list(directory)) {
            List<Path> runDirectories = children
                    .filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path runDirectory : runDirectories) {
                loadRun(runDirectory);
            }
            if (!runs.isEmpty()) {
                log.info("Loaded {} simulation run(s) from {}", runs.size(), directory);
            }
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException("Cannot scan simulation run directory " + directory, ex);
        }
    }

    private void loadRun(Path runDirectory) {
        String directoryName = runDirectory.getFileName().toString();
        Path recordFile = runDirectory.resolve(RUN_FILE);
        if (!Files.isRegularFile(recordFile)) {
            return;
        }
        try {
            SimRunRecord record = objectMapper.readValue(recordFile.toFile(), SimRunRecord.class);
            if (!directoryName.equals(record.runId())) {
                log.warn("Skipping {}: directory name does not match runId '{}'", recordFile, record.runId());
                return;
            }
            boolean completed = record.status() == null || SimRunRecord.STATUS_COMPLETED.equals(record.status());
            if (record.aggregate() == null && completed) {
                log.warn("Skipping {}: run record has no aggregate KPIs", recordFile);
                return;
            }
            if (isUnfinished(record.status())) {
                record = recoverInterrupted(runDirectory, record);
            }
            runs.put(record.runId(), record);
        } catch (IOException | RuntimeException ex) {
            log.warn("Skipping unreadable simulation run {}: {}", recordFile, ex.getMessage());
        }
    }

    private static boolean isUnfinished(String status) {
        return SimRunRecord.STATUS_QUEUED.equals(status) || SimRunRecord.STATUS_RUNNING.equals(status);
    }

    /**
     * An async run that was QUEUED or RUNNING when the service stopped can never finish; mark it
     * FAILED on disk and in memory so clients do not poll forever.
     */
    private SimRunRecord recoverInterrupted(Path runDirectory, SimRunRecord record) {
        SimRunRecord failed = new SimRunRecord(
                record.runId(),
                record.scenarioId(),
                SimRunRecord.STATUS_FAILED,
                record.createdAt(),
                record.detail(),
                record.seeds(),
                record.kpis(),
                null,
                List.of(),
                INTERRUPTED_ERROR);
        try {
            writeRecord(runDirectory, failed);
            log.warn("Marked unfinished simulation run {} ({}) as FAILED: {}",
                    record.runId(), record.status(), INTERRUPTED_ERROR);
            return failed;
        } catch (IOException ex) {
            log.warn("Could not mark unfinished simulation run {} as FAILED: {}", record.runId(), ex.getMessage());
            return failed;
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException cleanupFailure) {
            log.warn("Could not clean up run directory {}: {}", directory, cleanupFailure.getMessage());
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
