package com.virtualpath.sim.api;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.virtualpath.sim.run.AsyncRunService;
import com.virtualpath.sim.run.EventLogFilter;
import com.virtualpath.sim.run.EventLogStreamer;
import com.virtualpath.sim.run.RunNotCompletedException;
import com.virtualpath.sim.run.RunNotFoundException;
import com.virtualpath.sim.run.RunSeedNotFoundException;
import com.virtualpath.sim.run.RunStore;
import com.virtualpath.sim.run.SimRunRecord;
import com.virtualpath.sim.run.SimRunRequest;
import com.virtualpath.sim.run.SimRunService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Simulation run endpoints ({@code /api/v1/sim-runs}): synchronous or opt-in asynchronous run
 * creation, run records and filtered/compressed NDJSON event log streaming.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Simulation Runs", description = "Create simulation runs (sync or async) and stream NDJSON event logs with filtering and gzip.")
public class SimRunController {

    /** Media type of NDJSON event logs ({@code application/x-ndjson}; UTF-8). */
    public static final MediaType NDJSON = new MediaType("application", "x-ndjson", StandardCharsets.UTF_8);

    private static final Logger log = LoggerFactory.getLogger(SimRunController.class);

    private final SimRunService simRunService;
    private final AsyncRunService asyncRunService;
    private final RunStore runStore;
    private final EventLogStreamer eventLogStreamer;

    public SimRunController(SimRunService simRunService, AsyncRunService asyncRunService, RunStore runStore,
            EventLogStreamer eventLogStreamer) {
        this.simRunService = simRunService;
        this.asyncRunService = asyncRunService;
        this.runStore = runStore;
        this.eventLogStreamer = eventLogStreamer;
    }

    /**
     * Validates the stored scenario, simulates every requested (or configured) seed and persists
     * the run. Synchronous by default: returns {@code 201} with the {@code COMPLETED} run record
     * and a {@code Location} header. With {@code async=true} (query parameter or body field) the
     * run is persisted as {@code QUEUED}, scheduled on the bounded background executor and
     * returned with {@code 202 Accepted}.
     */
    @PostMapping("/sim-runs")
    @Operation(summary = "Create and execute a simulation run (synchronous, or asynchronous with async=true)", description = "Validates the stored scenario with the deterministic rule engine and simulates every requested seed. Synchronous by default (201 COMPLETED). With async=true (query parameter, or body field when the query parameter is absent) the run is returned immediately as 202 QUEUED and executed on a bounded background executor (QUEUED -> RUNNING -> COMPLETED/FAILED). The query parameter takes precedence over the body field. Queue full returns 503 RUN_QUEUE_FULL and records the run as FAILED.")
    public ResponseEntity<SimRunRecord> createRun(
            @Parameter(description = "Opt-in asynchronous execution; defaults to false, or to the body field 'async' when present. Takes precedence over the body field.")
            @RequestParam(name = "async", required = false) Boolean async,
            @Valid @RequestBody SimRunRequest request) {
        boolean asyncRequested = async != null ? async : Boolean.TRUE.equals(request.async());
        if (asyncRequested) {
            SimRunRecord queued = asyncRunService.submit(request);
            URI location = runLocation(queued.runId());
            return ResponseEntity.accepted().location(location).body(queued);
        }
        SimRunRecord run = simRunService.createRun(request);
        URI location = runLocation(run.runId());
        return ResponseEntity.created(location).body(run);
    }

    /**
     * Lists persisted runs, newest first; optionally filtered by {@code scenarioId}.
     */
    @GetMapping("/sim-runs")
    @Operation(summary = "List persisted simulation runs, newest first", description = "Returns run records including their current status (QUEUED, RUNNING, COMPLETED or FAILED) and error message for failed async runs. Optional scenarioId filter.")
    public List<SimRunRecord> listRuns(
            @Parameter(description = "Only return runs of this scenario")
            @RequestParam(name = "scenarioId", required = false) String scenarioId) {
        return scenarioId == null ? runStore.findAll() : runStore.findByScenarioId(scenarioId);
    }

    /**
     * Returns one persisted run record.
     */
    @GetMapping("/sim-runs/{runId}")
    @Operation(summary = "Get one simulation run record (status, KPIs, aggregate, event log references)")
    public SimRunRecord getRun(@PathVariable String runId) {
        return runStore.findById(runId).orElseThrow(() -> new RunNotFoundException(runId));
    }

    /**
     * Streams the NDJSON event log of one seed as {@code application/x-ndjson}. When {@code seed}
     * is omitted the first seed of the run is served. Optional filters narrow the emitted lines
     * (AND-combined; {@code limit} caps the number of matching lines); when the client sends
     * {@code Accept-Encoding: gzip} the body is gzip-compressed with {@code Content-Encoding: gzip}.
     * Only {@code COMPLETED} runs have event logs; pending or failed runs return
     * {@code 409 RUN_NOT_COMPLETED}.
     */
    @GetMapping("/sim-runs/{runId}/events")
    @Operation(summary = "Stream the NDJSON event log of one seed (filterable, gzip-capable)", description = "Streams events-<seed>.ndjson as application/x-ndjson. All supplied filters are AND-combined: from <= t < to; stationId matches event stationId, entityId == stationId, or buffer entity ids prefixed 'stationId.'; entityType is one of job/machine/buffer/order/shift; types is a comma-separated subset of SimEvent v1 types; limit caps emitted matching lines (0 yields an empty body). Without filters the log is streamed byte-identically. Accept-Encoding: gzip yields Content-Encoding: gzip. Async runs return 409 RUN_NOT_COMPLETED until COMPLETED.")
    public void getEvents(
            @PathVariable String runId,
            @Parameter(description = "Replication seed; defaults to the first seed of the run")
            @RequestParam(name = "seed", required = false) Integer seed,
            @Parameter(description = "Inclusive lower bound on event time t (simulation seconds)")
            @RequestParam(name = "from", required = false) Double from,
            @Parameter(description = "Exclusive upper bound on event time t (simulation seconds)")
            @RequestParam(name = "to", required = false) Double to,
            @Parameter(description = "Station id: matches event stationId, entityId == stationId, or buffer entity ids prefixed 'stationId.'")
            @RequestParam(name = "stationId", required = false) String stationId,
            @Parameter(description = "Entity type: job, machine, buffer, order or shift")
            @RequestParam(name = "entityType", required = false) String entityType,
            @Parameter(description = "Comma-separated event types: job.arrive, job.start, job.finish, machine.state, buffer.push, buffer.pop, order.done, shift.change")
            @RequestParam(name = "types", required = false) String types,
            @Parameter(description = "Maximum number of matching lines to emit; 0 emits an empty body")
            @RequestParam(name = "limit", required = false) Integer limit,
            @Parameter(hidden = true)
            @RequestHeader(value = HttpHeaders.ACCEPT_ENCODING, required = false) String acceptEncoding,
            HttpServletResponse response) {
        SimRunRecord run = runStore.findById(runId).orElseThrow(() -> new RunNotFoundException(runId));
        if (!SimRunRecord.STATUS_COMPLETED.equals(run.status())) {
            throw new RunNotCompletedException(run.runId(), run.status(), run.error());
        }
        EventLogFilter filter = EventLogFilter.of(from, to, stationId, entityType, types, limit);
        int resolvedSeed = seed != null ? seed : run.seeds().get(0);
        if (!run.seeds().contains(resolvedSeed)) {
            throw new RunSeedNotFoundException(runId, resolvedSeed);
        }
        Path file = runStore.eventLogFile(runId, resolvedSeed)
                .orElseThrow(() -> new RunSeedNotFoundException(runId, resolvedSeed));

        boolean gzip = acceptsGzip(acceptEncoding);
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(NDJSON.toString());
        response.setHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        if (gzip) {
            response.setHeader(HttpHeaders.CONTENT_ENCODING, "gzip");
        }
        try (OutputStream raw = response.getOutputStream()) {
            if (gzip) {
                try (GZIPOutputStream compressed = new GZIPOutputStream(raw)) {
                    eventLogStreamer.write(file, filter, compressed);
                }
            } else {
                eventLogStreamer.write(file, filter, raw);
            }
        } catch (IOException ex) {
            // Streaming has already started (headers/body may be committed); there is no JSON error to send.
            log.warn("Event stream for run {} seed {} ended with an I/O error: {}", runId, resolvedSeed, ex.getMessage());
        }
    }

    private static URI runLocation(String runId) {
        return ServletUriComponentsBuilder.fromCurrentRequest()
                .replaceQuery(null)
                .path("/{runId}")
                .buildAndExpand(runId)
                .toUri();
    }

    /**
     * Minimal {@code Accept-Encoding} negotiation: {@code true} when {@code gzip} (or
     * {@code x-gzip}, or {@code *}) is accepted with a quality greater than zero and not
     * explicitly excluded.
     */
    static boolean acceptsGzip(String acceptEncoding) {
        if (acceptEncoding == null || acceptEncoding.isBlank()) {
            return false;
        }
        double gzipQuality = -1.0;
        double wildcardQuality = -1.0;
        for (String part : acceptEncoding.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] pieces = trimmed.split(";");
            String coding = pieces[0].trim().toLowerCase(Locale.ROOT);
            double quality = 1.0;
            for (int i = 1; i < pieces.length; i++) {
                String parameter = pieces[i].trim();
                if (parameter.regionMatches(true, 0, "q=", 0, 2)) {
                    try {
                        quality = Double.parseDouble(parameter.substring(2).trim());
                    } catch (NumberFormatException ex) {
                        quality = 0.0;
                    }
                }
            }
            if (!(quality > 0.0)) {
                quality = 0.0;
            }
            if (coding.equals("gzip") || coding.equals("x-gzip")) {
                gzipQuality = Math.max(gzipQuality, quality);
            } else if (coding.equals("*")) {
                wildcardQuality = Math.max(wildcardQuality, quality);
            }
        }
        if (gzipQuality >= 0.0) {
            return gzipQuality > 0.0;
        }
        return wildcardQuality > 0.0;
    }
}
