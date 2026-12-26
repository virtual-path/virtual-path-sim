package com.virtualpath.sim.plc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Deterministic scan-cycle PLC interpreter.
 *
 * <p>Scans execute at {@code t = 0, scanCycleMs, 2 * scanCycleMs, ...} up to
 * {@code floor(durationMs / scanCycleMs) * scanCycleMs}. Before each scan all timed stimuli
 * with {@code atMs <= t} are applied in event order, then the rungs are evaluated in program
 * order and outputs take effect immediately. Timers accumulate the scan cycle only on scans
 * after the one at which their input became {@code true} (so a {@code TON} of 30 ms driven
 * true at t=0 turns on at t=30 ms, and one driven true at t=20 turns on at t=50 ms). Counters
 * count rising edges of their rung result. A run is a pure function of the scenario: identical
 * input always yields an identical {@link PlcRunResult}.
 */
public final class PlcRunner {

    public static final String TRACE_INPUT = "INPUT";
    public static final String TRACE_MEMORY = "MEMORY";
    public static final String TRACE_DB = "DB";
    public static final String TRACE_OUTPUT = "OUTPUT";
    public static final String TRACE_PLANT = "PLANT";

    /**
     * Validates and runs a scenario.
     *
     * @throws PlcScenarioException when the scenario is invalid or exceeds the trace limit
     */
    public PlcRunResult run(PlcScenario scenario) {
        PlcValidator.requireValid(scenario);
        return execute(scenario);
    }

    private static final class TimerState {
        final String name;
        final String kind;
        final PlcAddress outputAddress;
        final long presetMs;
        long elapsedMs;
        boolean done;
        boolean prevInput;

        TimerState(String name, String kind, PlcAddress outputAddress, long presetMs) {
            this.name = name;
            this.kind = kind;
            this.outputAddress = outputAddress;
            this.presetMs = presetMs;
        }
    }

    private static final class CounterState {
        final String name;
        final PlcAddress outputAddress;
        final int preset;
        final PlcAddress resetAddress;
        int count;
        boolean done;
        boolean lastInput;

        CounterState(String name, PlcAddress outputAddress, int preset, PlcAddress resetAddress) {
            this.name = name;
            this.outputAddress = outputAddress;
            this.preset = preset;
            this.resetAddress = resetAddress;
        }
    }

    private record CompiledCondition(PlcAddress address, boolean normallyClosed, String op, long value) {
    }

    private record CompiledRung(
            List<CompiledCondition> series,
            List<List<CompiledCondition>> parallel,
            String outputKind,
            PlcAddress outputAddress,
            String outputName) {
    }

    private record ScheduledEvent(long timeMs, long order, String action, PlcAddress address, boolean bitValue,
            Long numericValue) {
    }

    private PlcRunResult execute(PlcScenario scenario) {
        long scanCycleMs = scenario.scanCycleMs() != null ? scenario.scanCycleMs() : PlcValidator.DEFAULT_SCAN_CYCLE_MS;
        long durationMs = scenario.durationMs();
        int scanCount = (int) (durationMs / scanCycleMs + 1);

        Map<String, PlcAddress> bitAddresses = new HashMap<>();
        TreeSet<String> inputKeys = new TreeSet<>();
        TreeSet<String> outputKeys = new TreeSet<>();
        TreeSet<String> memoryKeys = new TreeSet<>();
        List<PlcAddress> dbReferences = new ArrayList<>();

        // Compile the ladder program and collect referenced locations.
        List<CompiledRung> rungs = new ArrayList<>();
        Map<String, TimerState> timers = new LinkedHashMap<>();
        Map<String, CounterState> counters = new LinkedHashMap<>();
        for (PlcRung rung : scenario.program().rungs()) {
            List<CompiledCondition> series = compileConditions(rung.conditions(), bitAddresses, inputKeys, outputKeys,
                    memoryKeys, dbReferences);
            List<List<CompiledCondition>> parallel = new ArrayList<>();
            if (rung.parallel() != null) {
                for (List<PlcCondition> branch : rung.parallel()) {
                    parallel.add(compileConditions(branch, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences));
                }
            }
            PlcOutput output = rung.output();
            PlcAddress outputAddress = PlcAddress.parse(output.address());
            registerBit(outputAddress, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
            switch (output.kind()) {
                case "TON", "TOF" -> timers.put(output.name(),
                        new TimerState(output.name(), output.kind(), outputAddress, output.presetMs()));
                case "CTU" -> {
                    PlcAddress reset = output.resetAddress() == null ? null : PlcAddress.parse(output.resetAddress());
                    if (reset != null) {
                        registerBit(reset, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
                    }
                    counters.put(output.name(), new CounterState(output.name(), outputAddress, output.preset(), reset));
                }
                default -> {
                    // COIL / SET / RESET have no instance state
                }
            }
            rungs.add(new CompiledRung(series, parallel, output.kind(), outputAddress, output.name()));
        }

        List<PlcEvent> events = scenario.events() == null ? List.of() : scenario.events();
        List<ScheduledEvent> scheduled = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            PlcEvent event = events.get(i);
            PlcAddress address = PlcAddress.parse(event.address());
            registerBitOrDbReference(address, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
            long order = i * 2L;
            switch (event.kind()) {
                case "SET_BIT" -> scheduled.add(new ScheduledEvent(event.atMs(), order, "SET_BIT", address, true, null));
                case "CLEAR_BIT" -> scheduled.add(new ScheduledEvent(event.atMs(), order, "CLEAR_BIT", address, false, null));
                case "PULSE_BIT" -> {
                    scheduled.add(new ScheduledEvent(event.atMs(), order, "SET_BIT", address, true, null));
                    scheduled.add(new ScheduledEvent(event.atMs() + event.durationMs(), order + 1, "CLEAR_BIT", address,
                            false, null));
                }
                case "WRITE_VALUE" -> scheduled.add(new ScheduledEvent(event.atMs(), order, "WRITE_VALUE", address,
                        false, event.value()));
                default -> throw new IllegalStateException("unexpected event kind " + event.kind());
            }
        }
        scheduled.sort(Comparator.comparingLong(ScheduledEvent::timeMs).thenComparingLong(ScheduledEvent::order));

        PlcPlantEngine plant = null;
        if (scenario.plant() != null) {
            plant = new PlcPlantEngine(scenario.plant(), scenario.program().id());
            for (PlcAddress address : plant.addresses()) {
                registerBitOrDbReference(address, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
            }
        }

        PlcMemory memory = new PlcMemory();
        for (PlcAddress reference : dbReferences) {
            if (reference.isBit()) {
                memory.readBit(reference);
            } else {
                memory.readNumeric(reference);
            }
        }

        List<String> outputAddressKeys = new ArrayList<>(outputKeys);
        Map<String, Integer> outputIndex = new HashMap<>();
        PlcAddress[] outputAddressList = new PlcAddress[outputAddressKeys.size()];
        for (int i = 0; i < outputAddressKeys.size(); i++) {
            outputIndex.put(outputAddressKeys.get(i), i);
            outputAddressList[i] = bitAddresses.get(outputAddressKeys.get(i));
        }
        long[] onMs = new long[outputAddressList.length];
        boolean[] lastOn = new boolean[outputAddressList.length];

        List<PlcTraceEvent> trace = new ArrayList<>();
        PlcPlantEngine.Listener plantListener = new PlcPlantEngine.Listener() {
            @Override
            public void bitChanged(long tMs, PlcAddress address, boolean value) {
                addTrace(trace, tMs, externalTraceKind(address), address.canonical(), value);
            }

            @Override
            public void plantStateChanged(long tMs, String deviceId, String state) {
                addTrace(trace, tMs, TRACE_PLANT, deviceId, state);
            }
        };
        int eventPointer = 0;
        long prevT = 0;
        for (int n = 0; n < scanCount; n++) {
            long t = n * scanCycleMs;
            if (n > 0) {
                long interval = t - prevT;
                for (int i = 0; i < lastOn.length; i++) {
                    if (lastOn[i]) {
                        onMs[i] += interval;
                    }
                }
            }
            if (plant != null) {
                plant.update(t, n == 0 ? 0L : scanCycleMs, memory, plantListener);
            }
            while (eventPointer < scheduled.size() && scheduled.get(eventPointer).timeMs() <= t) {
                applyEvent(scheduled.get(eventPointer), t, memory, trace);
                eventPointer++;
            }
            for (CompiledRung rung : rungs) {
                boolean result = evalRung(rung, memory);
                switch (rung.outputKind()) {
                    case "COIL" -> writeOutput(rung.outputAddress(), result, t, memory, trace);
                    case "SET" -> {
                        if (result) {
                            writeOutput(rung.outputAddress(), true, t, memory, trace);
                        }
                    }
                    case "RESET" -> {
                        if (result) {
                            writeOutput(rung.outputAddress(), false, t, memory, trace);
                        }
                    }
                    case "TON", "TOF" -> evalTimer(timers.get(rung.outputName()), result, scanCycleMs, t, memory, trace);
                    case "CTU" -> evalCounter(counters.get(rung.outputName()), result, t, memory, trace);
                    default -> throw new IllegalStateException("unexpected output kind " + rung.outputKind());
                }
            }
            for (int i = 0; i < outputAddressList.length; i++) {
                lastOn[i] = memory.readBit(outputAddressList[i]);
            }
            prevT = t;
        }
        long tail = durationMs - prevT;
        if (tail > 0) {
            for (int i = 0; i < lastOn.length; i++) {
                if (lastOn[i]) {
                    onMs[i] += tail;
                }
            }
        }

        TreeMap<String, Boolean> outputs = new TreeMap<>();
        for (String key : outputKeys) {
            outputs.put(key, memory.readBit(bitAddresses.get(key)));
        }
        TreeMap<String, Boolean> inputs = new TreeMap<>();
        for (String key : inputKeys) {
            inputs.put(key, memory.readBit(bitAddresses.get(key)));
        }
        TreeMap<String, Boolean> memoryBits = new TreeMap<>();
        for (String key : memoryKeys) {
            memoryBits.put(key, memory.readBit(bitAddresses.get(key)));
        }

        Map<String, Integer> transitions = new HashMap<>();
        for (PlcTraceEvent entry : trace) {
            if (TRACE_OUTPUT.equals(entry.kind()) && outputIndex.containsKey(entry.address())) {
                transitions.merge(entry.address(), 1, Integer::sum);
            }
        }
        List<PlcOutputStats> outputStats = new ArrayList<>();
        for (int i = 0; i < outputAddressList.length; i++) {
            String key = outputAddressKeys.get(i);
            outputStats.add(new PlcOutputStats(key, transitions.getOrDefault(key, 0), onMs[i]));
        }

        List<PlcTimerState> timerStates = timers.values().stream()
                .sorted(Comparator.comparing(timer -> timer.name))
                .map(timer -> new PlcTimerState(timer.name, timer.kind, timer.outputAddress.canonical(),
                        timer.presetMs, timer.elapsedMs, timer.done))
                .toList();
        List<PlcCounterState> counterStates = counters.values().stream()
                .sorted(Comparator.comparing(counter -> counter.name))
                .map(counter -> new PlcCounterState(counter.name, counter.outputAddress.canonical(), counter.preset,
                        counter.resetAddress == null ? null : counter.resetAddress.canonical(), counter.count,
                        counter.done))
                .toList();

        List<PlcPlantStats> plantStats = plant == null ? null : plant.stats();
        PlcKpis kpis = plant == null ? null : plant.kpis();

        return new PlcRunResult(
                PlcValidator.SCHEMA_VERSION,
                scenario.name(),
                durationMs,
                scanCycleMs,
                scanCount,
                outputs,
                inputs,
                memoryBits,
                memory.dataBlockSnapshot(),
                timerStates,
                counterStates,
                outputStats,
                plantStats,
                kpis,
                List.copyOf(trace));
    }

    private static List<CompiledCondition> compileConditions(List<PlcCondition> conditions,
            Map<String, PlcAddress> bitAddresses, TreeSet<String> inputKeys, TreeSet<String> outputKeys,
            TreeSet<String> memoryKeys, List<PlcAddress> dbReferences) {
        List<CompiledCondition> compiled = new ArrayList<>(conditions.size());
        for (PlcCondition condition : conditions) {
            PlcAddress address = PlcAddress.parse(condition.address());
            registerBitOrDbReference(address, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
            compiled.add(new CompiledCondition(address, Boolean.TRUE.equals(condition.normallyClosed()),
                    condition.op(), condition.value() == null ? 0L : condition.value()));
        }
        return compiled;
    }

    private static void registerBitOrDbReference(PlcAddress address, Map<String, PlcAddress> bitAddresses,
            TreeSet<String> inputKeys, TreeSet<String> outputKeys, TreeSet<String> memoryKeys,
            List<PlcAddress> dbReferences) {
        if (address.isBit()) {
            registerBit(address, bitAddresses, inputKeys, outputKeys, memoryKeys, dbReferences);
        } else {
            dbReferences.add(address);
        }
    }

    private static void registerBit(PlcAddress address, Map<String, PlcAddress> bitAddresses,
            TreeSet<String> inputKeys, TreeSet<String> outputKeys, TreeSet<String> memoryKeys,
            List<PlcAddress> dbReferences) {
        String key = address.canonical();
        bitAddresses.putIfAbsent(key, address);
        switch (address.area()) {
            case I -> inputKeys.add(key);
            case Q -> outputKeys.add(key);
            case M -> memoryKeys.add(key);
            case DB -> dbReferences.add(address);
        }
    }

    private static boolean evalRung(CompiledRung rung, PlcMemory memory) {
        for (CompiledCondition condition : rung.series()) {
            if (!evalCondition(condition, memory)) {
                return false;
            }
        }
        if (rung.parallel().isEmpty()) {
            return true;
        }
        for (List<CompiledCondition> branch : rung.parallel()) {
            boolean branchTrue = true;
            for (CompiledCondition condition : branch) {
                if (!evalCondition(condition, memory)) {
                    branchTrue = false;
                    break;
                }
            }
            if (branchTrue) {
                return true;
            }
        }
        return false;
    }

    private static boolean evalCondition(CompiledCondition condition, PlcMemory memory) {
        boolean result;
        if (condition.address().isBit()) {
            result = memory.readBit(condition.address());
        } else {
            long actual = memory.readNumeric(condition.address());
            long expected = condition.value();
            result = switch (condition.op()) {
                case "==" -> actual == expected;
                case "!=" -> actual != expected;
                case "<" -> actual < expected;
                case "<=" -> actual <= expected;
                case ">" -> actual > expected;
                case ">=" -> actual >= expected;
                default -> throw new IllegalStateException("unexpected comparison operator " + condition.op());
            };
        }
        return condition.normallyClosed() != result;
    }

    private static void applyEvent(ScheduledEvent scheduled, long t, PlcMemory memory, List<PlcTraceEvent> trace) {
        if ("WRITE_VALUE".equals(scheduled.action())) {
            long value = scheduled.numericValue();
            if (memory.readNumeric(scheduled.address()) == value) {
                return;
            }
            memory.writeNumeric(scheduled.address(), value);
            Object boxed = scheduled.address().type() == PlcAddress.Type.DWORD ? (Object) value : (Object) (int) value;
            addTrace(trace, t, TRACE_DB, scheduled.address().canonical(), boxed);
            return;
        }
        boolean value = scheduled.bitValue();
        if (memory.readBit(scheduled.address()) == value) {
            return;
        }
        memory.writeBit(scheduled.address(), value);
        addTrace(trace, t, externalTraceKind(scheduled.address()), scheduled.address().canonical(), value);
    }

    private static String externalTraceKind(PlcAddress address) {
        return switch (address.area()) {
            case I -> TRACE_INPUT;
            case M -> TRACE_MEMORY;
            default -> TRACE_DB;
        };
    }

    private static void evalTimer(TimerState timer, boolean input, long scanCycleMs, long t, PlcMemory memory,
            List<PlcTraceEvent> trace) {
        if ("TON".equals(timer.kind)) {
            if (input) {
                if (timer.prevInput) {
                    timer.elapsedMs = Math.min(timer.presetMs, timer.elapsedMs + scanCycleMs);
                }
                timer.done = timer.elapsedMs >= timer.presetMs;
            } else {
                timer.elapsedMs = 0;
                timer.done = false;
            }
            timer.prevInput = input;
        } else {
            // TOF: on while input is true, stays on for presetMs after the falling edge.
            if (input) {
                timer.elapsedMs = 0;
                timer.done = true;
            } else if (timer.prevInput) {
                timer.elapsedMs = 0;
                if (timer.presetMs == 0) {
                    timer.done = false;
                }
            } else if (timer.done) {
                timer.elapsedMs = Math.min(timer.presetMs, timer.elapsedMs + scanCycleMs);
                if (timer.elapsedMs >= timer.presetMs) {
                    timer.done = false;
                }
            }
            timer.prevInput = input;
        }
        writeOutput(timer.outputAddress, timer.done, t, memory, trace);
    }

    private static void evalCounter(CounterState counter, boolean input, long t, PlcMemory memory,
            List<PlcTraceEvent> trace) {
        boolean reset = counter.resetAddress != null && memory.readBit(counter.resetAddress);
        boolean rising = input && !counter.lastInput;
        counter.lastInput = input;
        if (reset) {
            counter.count = 0;
            counter.done = false;
        } else {
            if (rising && counter.count < Integer.MAX_VALUE) {
                counter.count++;
            }
            counter.done = counter.count >= counter.preset;
        }
        writeOutput(counter.outputAddress, counter.done, t, memory, trace);
    }

    private static void writeOutput(PlcAddress address, boolean value, long t, PlcMemory memory,
            List<PlcTraceEvent> trace) {
        if (memory.readBit(address) == value) {
            return;
        }
        memory.writeBit(address, value);
        addTrace(trace, t, TRACE_OUTPUT, address.canonical(), value);
    }

    private static void addTrace(List<PlcTraceEvent> trace, long t, String kind, String address, Object value) {
        if (trace.size() >= PlcValidator.MAX_TRACE_EVENTS) {
            throw new PlcScenarioException("PLC scenario exceeded the trace limit.", List.of(
                    "trace: more than " + PlcValidator.MAX_TRACE_EVENTS
                            + " change events were produced; reduce durationMs, increase scanCycleMs or simplify stimuli."));
        }
        trace.add(new PlcTraceEvent(t, kind, address, value));
    }
}
