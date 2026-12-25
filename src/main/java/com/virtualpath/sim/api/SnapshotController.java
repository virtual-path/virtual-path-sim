package com.virtualpath.sim.api;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.virtualpath.sim.snapshot.SnapshotRequest;
import com.virtualpath.sim.snapshot.SnapshotRecord;
import com.virtualpath.sim.snapshot.SnapshotService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Scenario snapshot endpoints ({@code /api/v1/scenarios/{scenarioId}/snapshots}).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Snapshots", description = "Immutable scenario snapshots with optional run KPI summaries.")
public class SnapshotController {

    private final SnapshotService snapshotService;

    public SnapshotController(SnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    /**
     * Takes an immutable snapshot of the stored scenario; returns 201 with the snapshot and a
     * {@code Location} header.
     */
    @PostMapping("/scenarios/{scenarioId}/snapshots")
    @Operation(summary = "Take an immutable snapshot of a stored scenario")
    public ResponseEntity<SnapshotRecord> createSnapshot(
            @PathVariable String scenarioId,
            @Valid @RequestBody SnapshotRequest request) {
        SnapshotRecord snapshot = snapshotService.createSnapshot(scenarioId, request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{snapshotId}")
                .buildAndExpand(snapshot.snapshotId())
                .toUri();
        return ResponseEntity.created(location).body(snapshot);
    }

    /**
     * Lists snapshots of a stored scenario, newest first.
     */
    @GetMapping("/scenarios/{scenarioId}/snapshots")
    @Operation(summary = "List snapshots of a stored scenario, newest first")
    public List<SnapshotRecord> listSnapshots(@PathVariable String scenarioId) {
        return snapshotService.listSnapshots(scenarioId);
    }

    /**
     * Returns one snapshot of a scenario.
     */
    @GetMapping("/scenarios/{scenarioId}/snapshots/{snapshotId}")
    @Operation(summary = "Get one snapshot of a stored scenario")
    public SnapshotRecord getSnapshot(
            @PathVariable String scenarioId,
            @PathVariable String snapshotId) {
        return snapshotService.getSnapshot(scenarioId, snapshotId);
    }
}
