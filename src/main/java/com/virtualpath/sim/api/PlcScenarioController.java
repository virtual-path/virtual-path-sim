package com.virtualpath.sim.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.virtualpath.sim.plc.PlcExampleSummary;
import com.virtualpath.sim.plc.PlcRunResult;
import com.virtualpath.sim.plc.PlcScenario;
import com.virtualpath.sim.plc.PlcScenarioService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * PLC scenario simulator endpoints ({@code /api/v1/plc}): run a ladder scenario with timed
 * stimuli against a deterministic scan-cycle interpreter, and fetch the built-in examples.
 */
@RestController
@RequestMapping("/api/v1/plc")
@Tag(name = "PLC Scenario Simulator", description = "Deterministic scan-cycle PLC logic simulation: ladder rungs (contacts, coils, TON/TOF timers, CTU counters), numeric data block comparisons, timed I/O and DB stimuli, change trace and final memory snapshot.")
public class PlcScenarioController {

    private final PlcScenarioService plcScenarioService;

    public PlcScenarioController(PlcScenarioService plcScenarioService) {
        this.plcScenarioService = plcScenarioService;
    }

    /**
     * Validates and runs a PLC scenario; returns the final memory image, timer/counter states,
     * per-output statistics and the ordered change trace. {@code 400 INVALID_PLC_SCENARIO}
     * carries every contract violation in {@code details}.
     */
    @PostMapping("/scenarios/run")
    @Operation(summary = "Validate and run a PLC scan-cycle scenario (deterministic)", description = "Evaluates the ladder program from t=0 to durationMs at scanCycleMs (default 10ms). Events are applied before the scan at the first scan time >= atMs; rungs run in program order with immediate output effect. Supports COIL/SET/RESET outputs, TON/TOF timers (ms), CTU counters, bit contacts on I/Q/M/DBX and comparison contacts on DBn.DBBk/DBn.DBWk/DBn.DBDk. Returns final inputs/outputs/memory bits, data block words, timer/counter states, per-output transition count and on-time, and the change trace. Invalid scenarios return 400 INVALID_PLC_SCENARIO with details.")
    public PlcRunResult run(@RequestBody PlcScenario scenario) {
        return plcScenarioService.run(scenario);
    }

    /**
     * Lists the built-in PLC scenario examples.
     */
    @GetMapping("/examples")
    @Operation(summary = "List built-in PLC scenario examples (self-hold, CTU batch counter, Vision recipe handshake, cylinder -> vision -> sort)")
    public List<PlcExampleSummary> listExamples() {
        return plcScenarioService.examples();
    }

    /**
     * Returns one built-in PLC scenario example document; post it unchanged to
     * {@code POST /api/v1/plc/scenarios/run}.
     */
    @GetMapping("/examples/{exampleId}")
    @Operation(summary = "Get one built-in PLC scenario example document", description = "Returns a complete PlcScenario v1 document ready to POST to /api/v1/plc/scenarios/run. Unknown ids return 404 PLC_EXAMPLE_NOT_FOUND.")
    public PlcScenario getExample(@PathVariable String exampleId) {
        return plcScenarioService.example(exampleId);
    }
}
