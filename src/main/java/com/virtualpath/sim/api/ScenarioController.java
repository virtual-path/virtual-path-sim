package com.virtualpath.sim.api;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.ScenarioIdMismatchException;
import com.virtualpath.sim.scenario.ScenarioNotFoundException;
import com.virtualpath.sim.scenario.ScenarioStore;
import com.virtualpath.sim.validation.ScenarioValidator;
import com.virtualpath.sim.validation.ValidationResult;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Scenario v1 store and rule validation endpoints ({@code /api/v1}).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Scenarios", description = "Scenario v1 storage and deterministic rule validation.")
public class ScenarioController {

    private final ScenarioStore scenarioStore;
    private final ScenarioValidator scenarioValidator;

    public ScenarioController(ScenarioStore scenarioStore, ScenarioValidator scenarioValidator) {
        this.scenarioStore = scenarioStore;
        this.scenarioValidator = scenarioValidator;
    }

    /**
     * Stores a new scenario; returns 201 with the stored scenario and a {@code Location} header.
     */
    @PostMapping("/scenarios")
    @Operation(summary = "Store a new scenario")
    public ResponseEntity<Scenario> createScenario(@Valid @RequestBody Scenario scenario) {
        Scenario created = scenarioStore.create(scenario);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{scenarioId}")
                .buildAndExpand(created.scenarioId())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }

    /**
     * Replaces a stored scenario; the path id must match the body {@code scenarioId}.
     */
    @PutMapping("/scenarios/{scenarioId}")
    @Operation(summary = "Replace a stored scenario")
    public Scenario replaceScenario(
            @PathVariable String scenarioId,
            @Valid @RequestBody Scenario scenario) {
        if (!scenario.scenarioId().equals(scenarioId)) {
            throw new ScenarioIdMismatchException(scenarioId, scenario.scenarioId());
        }
        return scenarioStore.update(scenario);
    }

    /**
     * Returns a stored scenario by id.
     */
    @GetMapping("/scenarios/{scenarioId}")
    @Operation(summary = "Get a stored scenario")
    public Scenario getScenario(@PathVariable String scenarioId) {
        return scenarioStore.findById(scenarioId)
                .orElseThrow(() -> new ScenarioNotFoundException(scenarioId));
    }

    /**
     * Lists summaries of all stored scenarios, ordered by {@code scenarioId}.
     */
    @GetMapping("/scenarios")
    @Operation(summary = "List stored scenario summaries")
    public List<ScenarioSummary> listScenarios() {
        return scenarioStore.findAll().stream().map(ScenarioSummary::from).toList();
    }

    /**
     * Runs the deterministic rule engine against a stored scenario.
     */
    @PostMapping("/scenarios/{scenarioId}/validate")
    @Operation(summary = "Validate a stored scenario with the deterministic rule engine")
    public ValidationResult validateStoredScenario(@PathVariable String scenarioId) {
        Scenario scenario = scenarioStore.findById(scenarioId)
                .orElseThrow(() -> new ScenarioNotFoundException(scenarioId));
        return scenarioValidator.validate(scenario);
    }

    /**
     * Validates a scenario supplied in the request body without storing it (draft validation).
     */
    @PostMapping("/validate")
    @Operation(summary = "Validate a draft scenario supplied in the request body without storing it")
    public ValidationResult validateDraftScenario(@Valid @RequestBody Scenario scenario) {
        return scenarioValidator.validate(scenario);
    }
}
