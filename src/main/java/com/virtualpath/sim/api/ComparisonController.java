package com.virtualpath.sim.api;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.virtualpath.sim.run.ComparisonRequest;
import com.virtualpath.sim.run.ComparisonResult;
import com.virtualpath.sim.run.ComparisonService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * A/B (N-way) run comparison endpoint ({@code POST /api/v1/comparisons}).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Comparisons", description = "Compare two or more persisted runs against the first run (baseline).")
public class ComparisonController {

    private final ComparisonService comparisonService;

    public ComparisonController(ComparisonService comparisonService) {
        this.comparisonService = comparisonService;
    }

    /**
     * Compares two or more persisted runs against the first run (the baseline).
     */
    @PostMapping("/comparisons")
    @Operation(summary = "Compare two or more completed runs against the first run (baseline)")
    public ComparisonResult compare(@Valid @RequestBody ComparisonRequest request) {
        return comparisonService.compare(request);
    }
}
