package com.virtualpath.sim.api;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.virtualpath.sim.run.RunNotFoundException;
import com.virtualpath.sim.run.RunSeedNotFoundException;
import com.virtualpath.sim.run.RunStore;
import com.virtualpath.sim.run.SimRunRecord;
import com.virtualpath.sim.run.SimRunRequest;
import com.virtualpath.sim.run.SimRunService;

import jakarta.validation.Valid;

/**
 * Simulation run endpoints ({@code /api/v1/sim-runs}): synchronous run creation, run records and
 * NDJSON event log download.
 */
@RestController
@RequestMapping("/api/v1")
public class SimRunController {

    /** Media type of NDJSON event logs ({@code application/x-ndjson}; UTF-8). */
    public static final MediaType NDJSON = new MediaType("application", "x-ndjson", StandardCharsets.UTF_8);

    private final SimRunService simRunService;
    private final RunStore runStore;

    public SimRunController(SimRunService simRunService, RunStore runStore) {
        this.simRunService = simRunService;
        this.runStore = runStore;
    }

    /**
     * Validates the stored scenario, simulates every requested (or configured) seed and persists
     * the run; returns 201 with the run record and a {@code Location} header.
     */
    @PostMapping("/sim-runs")
    public ResponseEntity<SimRunRecord> createRun(@Valid @RequestBody SimRunRequest request) {
        SimRunRecord run = simRunService.createRun(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{runId}")
                .buildAndExpand(run.runId())
                .toUri();
        return ResponseEntity.created(location).body(run);
    }

    /**
     * Lists persisted runs, newest first; optionally filtered by {@code scenarioId}.
     */
    @GetMapping("/sim-runs")
    public List<SimRunRecord> listRuns(@RequestParam(required = false) String scenarioId) {
        return scenarioId == null ? runStore.findAll() : runStore.findByScenarioId(scenarioId);
    }

    /**
     * Returns one persisted run record.
     */
    @GetMapping("/sim-runs/{runId}")
    public SimRunRecord getRun(@PathVariable String runId) {
        return runStore.findById(runId).orElseThrow(() -> new RunNotFoundException(runId));
    }

    /**
     * Streams the NDJSON event log of one seed as {@code application/x-ndjson}. When {@code seed}
     * is omitted the first seed of the run is served.
     */
    @GetMapping("/sim-runs/{runId}/events")
    public ResponseEntity<Resource> getEvents(
            @PathVariable String runId,
            @RequestParam(required = false) Integer seed) {
        SimRunRecord run = runStore.findById(runId).orElseThrow(() -> new RunNotFoundException(runId));
        int resolvedSeed = seed != null ? seed : run.seeds().get(0);
        if (!run.seeds().contains(resolvedSeed)) {
            throw new RunSeedNotFoundException(runId, resolvedSeed);
        }
        Path file = runStore.eventLogFile(runId, resolvedSeed)
                .orElseThrow(() -> new RunSeedNotFoundException(runId, resolvedSeed));
        return ResponseEntity.status(HttpStatus.OK)
                .contentType(NDJSON)
                .body(new FileSystemResource(file));
    }
}
