package com.virtualpath.sim.snapshot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.virtualpath.sim.common.UtcClock;
import com.virtualpath.sim.run.RunNotFoundException;
import com.virtualpath.sim.run.RunStore;
import com.virtualpath.sim.run.SimRunRecord;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.ScenarioNotFoundException;
import com.virtualpath.sim.scenario.ScenarioStore;

/**
 * Creates and reads immutable scenario snapshots.
 *
 * <p>A snapshot stores a deep copy of the scenario JSON as it is at creation time, the SHA-256
 * hash of the compact JSON serialization of that document (the same text returned by
 * {@code GET /api/v1/scenarios/{scenarioId}}), a UTC creation timestamp and, optionally, the
 * aggregate KPI summaries of the referenced simulation runs.</p>
 */
@Service
public class SnapshotService {

    private final ScenarioStore scenarioStore;
    private final RunStore runStore;
    private final SnapshotStore snapshotStore;
    private final ObjectMapper objectMapper;

    public SnapshotService(ScenarioStore scenarioStore, RunStore runStore, SnapshotStore snapshotStore,
            ObjectMapper objectMapper) {
        this.scenarioStore = scenarioStore;
        this.runStore = runStore;
        this.snapshotStore = snapshotStore;
        this.objectMapper = objectMapper;
    }

    /**
     * Takes a snapshot of the stored scenario.
     *
     * @throws ScenarioNotFoundException if the scenario is not stored (404)
     * @throws RunNotFoundException if a referenced run id is unknown (404)
     * @throws SnapshotRequestException if a referenced run belongs to another scenario (400)
     */
    public SnapshotRecord createSnapshot(String scenarioId, SnapshotRequest request) {
        Scenario scenario = scenarioStore.findById(scenarioId)
                .orElseThrow(() -> new ScenarioNotFoundException(scenarioId));

        LinkedHashSet<String> uniqueRunIds = new LinkedHashSet<>();
        if (request.runIds() != null) {
            uniqueRunIds.addAll(request.runIds());
        }
        List<String> runIds = List.copyOf(uniqueRunIds);
        List<SnapshotRunKpi> runKpis = new ArrayList<>(runIds.size());
        for (String runId : runIds) {
            SimRunRecord run = runStore.findById(runId)
                    .orElseThrow(() -> new RunNotFoundException(runId));
            if (!scenarioId.equals(run.scenarioId())) {
                throw new SnapshotRequestException("Simulation run '" + runId + "' belongs to scenario '"
                        + run.scenarioId() + "', not '" + scenarioId + "'.");
            }
            runKpis.add(new SnapshotRunKpi(run.runId(), run.scenarioId(), run.seeds(), run.aggregate()));
        }

        JsonNode scenarioNode = objectMapper.valueToTree(scenario);
        String contentHash = sha256Hex(compactJson(scenarioNode));
        SnapshotRecord record = new SnapshotRecord(
                snapshotStore.newSnapshotId(),
                scenario.scenarioId(),
                request.label(),
                request.note(),
                UtcClock.now(),
                contentHash,
                runIds,
                runKpis,
                scenarioNode);
        return snapshotStore.create(record);
    }

    /**
     * Lists snapshots of a stored scenario, newest first.
     */
    public List<SnapshotRecord> listSnapshots(String scenarioId) {
        if (!scenarioStore.existsById(scenarioId)) {
            throw new ScenarioNotFoundException(scenarioId);
        }
        return snapshotStore.findByScenarioId(scenarioId);
    }

    /**
     * Fetches one snapshot of a scenario.
     */
    public SnapshotRecord getSnapshot(String scenarioId, String snapshotId) {
        return snapshotStore.findById(snapshotId)
                .filter(snapshot -> snapshot.scenarioId().equals(scenarioId))
                .orElseThrow(() -> new SnapshotNotFoundException(scenarioId, snapshotId));
    }

    /**
     * SHA-256 of the compact JSON serialization of a scenario document (the same bytes used for
     * {@code contentHash}). Exposed for verification and tests.
     */
    public String hashScenario(Scenario scenario) {
        return sha256Hex(compactJson(objectMapper.valueToTree(scenario)));
    }

    private String compactJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize scenario document for hashing", ex);
        }
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", ex);
        }
    }
}
