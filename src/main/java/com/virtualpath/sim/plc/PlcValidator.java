package com.virtualpath.sim.plc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Structural and semantic validation of {@link PlcScenario} documents. Every problem is
 * reported with a JSON-path-like location so callers get all violations in one pass.
 */
public final class PlcValidator {

    public static final String SCHEMA_VERSION = "1.0";
    public static final long DEFAULT_SCAN_CYCLE_MS = 10;
    public static final long MAX_DURATION_MS = 3_600_000;
    public static final long MAX_SCAN_CYCLE_MS = 60_000;
    public static final int MAX_SCANS = 200_000;
    public static final int MAX_RUNGS = 500;
    public static final int MAX_CONDITIONS_PER_GROUP = 64;
    public static final int MAX_PARALLEL_BRANCHES = 16;
    public static final int MAX_EVENTS = 10_000;
    public static final int MAX_TRACE_EVENTS = 100_000;
    public static final int MAX_COUNTER_PRESET = 1_000_000;
    public static final int MAX_NAME_LENGTH = 200;
    public static final int MAX_DESCRIPTION_LENGTH = 2_000;
    public static final int MAX_COMMENT_LENGTH = 500;

    public static final Set<String> OUTPUT_KINDS = Set.of("COIL", "SET", "RESET", "TON", "TOF", "CTU");
    public static final Set<String> COMPARISON_OPS = Set.of("==", "!=", "<", "<=", ">", ">=");
    public static final Set<String> EVENT_KINDS = Set.of("SET_BIT", "CLEAR_BIT", "PULSE_BIT", "WRITE_VALUE");

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_.-]{0,63}$");

    private PlcValidator() {
    }

    /**
     * Validates the scenario and returns all problems (empty when valid). The order of the
     * returned messages is stable for a given document.
     */
    public static List<String> validate(PlcScenario scenario) {
        List<String> errors = new ArrayList<>();
        if (scenario == null) {
            errors.add("scenario: request body must not be null.");
            return errors;
        }
        if (!SCHEMA_VERSION.equals(scenario.schemaVersion())) {
            errors.add("schemaVersion: must be \"" + SCHEMA_VERSION + "\".");
        }
        if (scenario.name() == null || scenario.name().isBlank()) {
            errors.add("name: must not be blank.");
        } else if (scenario.name().length() > MAX_NAME_LENGTH) {
            errors.add("name: must be at most " + MAX_NAME_LENGTH + " characters.");
        }
        if (scenario.description() != null && scenario.description().length() > MAX_DESCRIPTION_LENGTH) {
            errors.add("description: must be at most " + MAX_DESCRIPTION_LENGTH + " characters.");
        }

        long durationMs = 0;
        boolean durationValid = false;
        if (scenario.durationMs() == null) {
            errors.add("durationMs: must not be null.");
        } else if (scenario.durationMs() < 1 || scenario.durationMs() > MAX_DURATION_MS) {
            errors.add("durationMs: must be in 1.." + MAX_DURATION_MS + ".");
        } else {
            durationMs = scenario.durationMs();
            durationValid = true;
        }

        long scanCycleMs = DEFAULT_SCAN_CYCLE_MS;
        boolean scanValid = true;
        if (scenario.scanCycleMs() != null) {
            if (scenario.scanCycleMs() < 1 || scenario.scanCycleMs() > MAX_SCAN_CYCLE_MS) {
                errors.add("scanCycleMs: must be in 1.." + MAX_SCAN_CYCLE_MS + ".");
                scanValid = false;
            } else {
                scanCycleMs = scenario.scanCycleMs();
            }
        }
        if (durationValid && scanValid) {
            long scanCount = durationMs / scanCycleMs + 1;
            if (scanCount > MAX_SCANS) {
                errors.add("durationMs / scanCycleMs: produces " + scanCount + " scans (max " + MAX_SCANS + ").");
            }
        }

        validateProgram(scenario.program(), errors);
        validateEvents(scenario.events(), durationMs, durationValid, errors);
        return errors;
    }

    /** Validates and throws {@link PlcScenarioException} with all problems in {@code details}. */
    public static void requireValid(PlcScenario scenario) {
        List<String> errors = validate(scenario);
        if (!errors.isEmpty()) {
            throw new PlcScenarioException("PLC scenario validation failed.", errors);
        }
    }

    private static void validateProgram(PlcProgram program, List<String> errors) {
        if (program == null) {
            errors.add("program: must not be null.");
            return;
        }
        validateIdentifier(program.id(), "program.id", errors);
        if (program.name() != null && program.name().length() > MAX_NAME_LENGTH) {
            errors.add("program.name: must be at most " + MAX_NAME_LENGTH + " characters.");
        }
        if (program.rungs() == null || program.rungs().isEmpty()) {
            errors.add("program.rungs: must contain at least one rung.");
            return;
        }
        if (program.rungs().size() > MAX_RUNGS) {
            errors.add("program.rungs: must contain at most " + MAX_RUNGS + " rungs.");
        }
        Set<String> rungIds = new HashSet<>();
        Set<String> timerNames = new HashSet<>();
        Set<String> counterNames = new HashSet<>();
        for (int i = 0; i < program.rungs().size(); i++) {
            validateRung(program.rungs().get(i), "program.rungs[" + i + "]", rungIds, timerNames, counterNames, errors);
        }
    }

    private static void validateRung(PlcRung rung, String path, Set<String> rungIds, Set<String> timerNames,
            Set<String> counterNames, List<String> errors) {
        if (rung == null) {
            errors.add(path + ": rung must not be null.");
            return;
        }
        if (rung.id() == null || rung.id().isBlank()) {
            errors.add(path + ".id: must not be blank.");
        } else if (!IDENTIFIER.matcher(rung.id()).matches()) {
            errors.add(path + ".id: must match " + IDENTIFIER.pattern() + ".");
        } else if (!rungIds.add(rung.id())) {
            errors.add(path + ".id: duplicate rung id '" + rung.id() + "'.");
        }
        if (rung.comment() != null && rung.comment().length() > MAX_COMMENT_LENGTH) {
            errors.add(path + ".comment: must be at most " + MAX_COMMENT_LENGTH + " characters.");
        }
        validateConditionGroup(rung.conditions(), path + ".conditions", true, errors);
        if (rung.parallel() != null) {
            if (rung.parallel().size() > MAX_PARALLEL_BRANCHES) {
                errors.add(path + ".parallel: must contain at most " + MAX_PARALLEL_BRANCHES + " branches.");
            }
            for (int b = 0; b < rung.parallel().size(); b++) {
                validateConditionGroup(rung.parallel().get(b), path + ".parallel[" + b + "]", true, errors);
            }
        }
        validateOutput(rung.output(), path + ".output", timerNames, counterNames, errors);
    }

    private static void validateConditionGroup(List<PlcCondition> group, String path, boolean required,
            List<String> errors) {
        if (group == null || group.isEmpty()) {
            errors.add(path + ": must contain at least one condition.");
            return;
        }
        if (group.size() > MAX_CONDITIONS_PER_GROUP) {
            errors.add(path + ": must contain at most " + MAX_CONDITIONS_PER_GROUP + " conditions.");
        }
        for (int i = 0; i < group.size(); i++) {
            validateCondition(group.get(i), path + "[" + i + "]", errors);
        }
    }

    private static void validateCondition(PlcCondition condition, String path, List<String> errors) {
        if (condition == null) {
            errors.add(path + ": condition must not be null.");
            return;
        }
        PlcAddress address = parseAddress(condition.address(), path + ".address", errors);
        if (address == null) {
            return;
        }
        if (address.isBit()) {
            if (condition.op() != null) {
                errors.add(path + ".op: only valid for numeric data block addresses (DBn.DBBk, DBn.DBWk, DBn.DBDk).");
            }
            if (condition.value() != null) {
                errors.add(path + ".value: only valid for numeric data block addresses (DBn.DBBk, DBn.DBWk, DBn.DBDk).");
            }
            return;
        }
        if (condition.op() == null || !COMPARISON_OPS.contains(condition.op())) {
            errors.add(path + ".op: required for numeric addresses and must be one of ==, !=, <, <=, >, >=.");
        }
        if (condition.value() == null) {
            errors.add(path + ".value: required for numeric addresses.");
        } else if (condition.value() < 0 || condition.value() > address.maxValue()) {
            errors.add(path + ".value: must be in 0.." + address.maxValue() + " for " + address.canonical() + ".");
        }
    }

    private static void validateOutput(PlcOutput output, String path, Set<String> timerNames,
            Set<String> counterNames, List<String> errors) {
        if (output == null) {
            errors.add(path + ": must not be null.");
            return;
        }
        String kind = output.kind();
        if (kind == null || !OUTPUT_KINDS.contains(kind)) {
            errors.add(path + ".kind: must be one of COIL, SET, RESET, TON, TOF, CTU.");
            return;
        }
        PlcAddress address = parseAddress(output.address(), path + ".address", errors);
        if (address != null && (!address.isBit() || !address.isProgramWritableBit())) {
            errors.add(path + ".address: output must be a writable bit (Qn.b, Mn.b or DBn.DBXk.b); inputs (In.b) are read-only.");
        }
        switch (kind) {
            case "COIL", "SET", "RESET" -> {
                rejectField(output.name(), path + ".name", kind, errors);
                rejectField(output.presetMs(), path + ".presetMs", kind, errors);
                rejectField(output.preset(), path + ".preset", kind, errors);
                rejectField(output.resetAddress(), path + ".resetAddress", kind, errors);
            }
            case "TON", "TOF" -> {
                validateIdentifier(output.name(), path + ".name", errors);
                if (isIdentifier(output.name()) && !timerNames.add(output.name())) {
                    errors.add(path + ".name: duplicate timer name '" + output.name() + "'.");
                }
                if (output.presetMs() == null) {
                    errors.add(path + ".presetMs: required for " + kind + ".");
                } else if (output.presetMs() < 0 || output.presetMs() > MAX_DURATION_MS) {
                    errors.add(path + ".presetMs: must be in 0.." + MAX_DURATION_MS + ".");
                }
                rejectField(output.preset(), path + ".preset", kind, errors);
                rejectField(output.resetAddress(), path + ".resetAddress", kind, errors);
            }
            case "CTU" -> {
                validateIdentifier(output.name(), path + ".name", errors);
                if (isIdentifier(output.name()) && !counterNames.add(output.name())) {
                    errors.add(path + ".name: duplicate counter name '" + output.name() + "'.");
                }
                if (output.preset() == null) {
                    errors.add(path + ".preset: required for CTU.");
                } else if (output.preset() < 1 || output.preset() > MAX_COUNTER_PRESET) {
                    errors.add(path + ".preset: must be in 1.." + MAX_COUNTER_PRESET + ".");
                }
                rejectField(output.presetMs(), path + ".presetMs", kind, errors);
                if (output.resetAddress() != null) {
                    PlcAddress reset = parseAddress(output.resetAddress(), path + ".resetAddress", errors);
                    if (reset != null && !reset.isBit()) {
                        errors.add(path + ".resetAddress: must be a bit address (In.b, Qn.b, Mn.b or DBn.DBXk.b).");
                    }
                }
            }
            default -> {
                // unreachable: kind was validated above
            }
        }
    }

    private static void validateEvents(List<PlcEvent> events, long durationMs, boolean durationValid,
            List<String> errors) {
        if (events == null) {
            return;
        }
        if (events.size() > MAX_EVENTS) {
            errors.add("events: must contain at most " + MAX_EVENTS + " events.");
        }
        for (int i = 0; i < events.size(); i++) {
            String path = "events[" + i + "]";
            PlcEvent event = events.get(i);
            if (event == null) {
                errors.add(path + ": event must not be null.");
                continue;
            }
            boolean atValid = false;
            long atMs = 0;
            if (event.atMs() == null) {
                errors.add(path + ".atMs: must not be null.");
            } else if (event.atMs() < 0 || (durationValid && event.atMs() > durationMs)) {
                errors.add(path + ".atMs: must be in 0.." + durationMs + ".");
            } else {
                atMs = event.atMs();
                atValid = true;
            }
            String kind = event.kind();
            if (kind == null || !EVENT_KINDS.contains(kind)) {
                errors.add(path + ".kind: must be one of SET_BIT, CLEAR_BIT, PULSE_BIT, WRITE_VALUE.");
                continue;
            }
            PlcAddress address = parseAddress(event.address(), path + ".address", errors);
            switch (kind) {
                case "SET_BIT", "CLEAR_BIT" -> {
                    if (address != null && !address.isExternallyWritableBit()) {
                        errors.add(path + ".address: " + kind + " requires a bit in I, M or DB (Q outputs are driven by the program).");
                    }
                    rejectField(event.value(), path + ".value", kind, errors);
                    rejectField(event.durationMs(), path + ".durationMs", kind, errors);
                }
                case "PULSE_BIT" -> {
                    if (address != null && !address.isExternallyWritableBit()) {
                        errors.add(path + ".address: PULSE_BIT requires a bit in I, M or DB (Q outputs are driven by the program).");
                    }
                    rejectField(event.value(), path + ".value", kind, errors);
                    if (event.durationMs() == null) {
                        errors.add(path + ".durationMs: required for PULSE_BIT.");
                    } else if (event.durationMs() < 1 || event.durationMs() > MAX_DURATION_MS) {
                        errors.add(path + ".durationMs: must be in 1.." + MAX_DURATION_MS + ".");
                    } else if (atValid && durationValid && atMs + event.durationMs() > durationMs) {
                        errors.add(path + ": PULSE_BIT ends at " + (atMs + event.durationMs())
                                + "ms which exceeds durationMs " + durationMs + ".");
                    }
                }
                case "WRITE_VALUE" -> {
                    if (address != null && !address.isDbNumeric()) {
                        errors.add(path + ".address: WRITE_VALUE requires a numeric DB address (DBn.DBBk, DBn.DBWk or DBn.DBDk).");
                    }
                    if (event.value() == null) {
                        errors.add(path + ".value: required for WRITE_VALUE.");
                    } else if (address != null && address.isDbNumeric()
                            && (event.value() < 0 || event.value() > address.maxValue())) {
                        errors.add(path + ".value: must be in 0.." + address.maxValue() + " for " + address.canonical() + ".");
                    }
                    rejectField(event.durationMs(), path + ".durationMs", kind, errors);
                }
                default -> {
                    // unreachable: kind was validated above
                }
            }
        }
    }

    private static void validateIdentifier(String value, String path, List<String> errors) {
        if (value == null || value.isBlank()) {
            errors.add(path + ": must not be blank.");
        } else if (!isIdentifier(value)) {
            errors.add(path + ": must match " + IDENTIFIER.pattern() + ".");
        }
    }

    private static boolean isIdentifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches();
    }

    private static PlcAddress parseAddress(String text, String path, List<String> errors) {
        try {
            return PlcAddress.parse(text);
        } catch (IllegalArgumentException ex) {
            errors.add(path + ": " + ex.getMessage());
            return null;
        }
    }

    private static void rejectField(Object value, String path, String kind, List<String> errors) {
        if (value != null) {
            errors.add(path + ": not allowed for " + kind + ".");
        }
    }
}
