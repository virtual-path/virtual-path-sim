package com.virtualpath.sim.plc;

import java.util.ArrayList;
import java.util.List;

import com.virtualpath.sim.des.DeterministicRng;

/**
 * Runtime of a closed-loop {@link PlcPlant}. {@link #update} is called at the start of every scan
 * (before stimuli and rungs, after the previous scan wrote its outputs); each device reads the PLC
 * output bits, advances its physical state by {@code dtMs} and writes back sensor / result bits.
 * Random choices (stroke and inspection jitter, PASS/NG) are drawn from one
 * {@link DeterministicRng} stream per device keyed by {@code (programId, seed, "plant:" + deviceId)},
 * so results are reproducible and independent of device order or the JDK version.
 */
public final class PlcPlantEngine {

    /** Receives plant-driven bit changes and device state transitions for the change trace. */
    public interface Listener {
        void bitChanged(long tMs, PlcAddress address, boolean value);

        void plantStateChanged(long tMs, String deviceId, String state);
    }

    private abstract static class DeviceRuntime {
        final String id;
        final String kind;
        final DeterministicRng rng;

        DeviceRuntime(PlcDevice definition, DeterministicRng rng) {
            this.id = definition.id();
            this.kind = definition.kind();
            this.rng = rng;
        }

        abstract void update(long tMs, long dtMs, PlcMemory memory, Listener listener);

        abstract PlcPlantStats stats();

        void writeBit(PlcMemory memory, Listener listener, long tMs, PlcAddress address, boolean value) {
            if (memory.readBit(address) == value) {
                return;
            }
            memory.writeBit(address, value);
            listener.bitChanged(tMs, address, value);
        }

        long jittered(long baseMs, long jitterMs, long minimum) {
            if (jitterMs <= 0) {
                return Math.max(minimum, baseMs);
            }
            long span = jitterMs * 2 + 1;
            long delta = Math.floorMod(rng.nextLong(), span) - jitterMs;
            return Math.max(minimum, baseMs + delta);
        }
    }

    private static final class CylinderDevice extends DeviceRuntime {
        private static final String RETRACTED = "RETRACTED";
        private static final String EXTENDED = "EXTENDED";
        private static final String EXTENDING = "EXTENDING";
        private static final String RETRACTING = "RETRACTING";
        private static final String STALLED = "STALLED";
        private static final double EPSILON = 1e-9;

        private final PlcAddress extendOutput;
        private final PlcAddress retractOutput;
        private final PlcAddress extendedInput;
        private final PlcAddress retractedInput;
        private final long strokeMs;
        private final long retractMs;
        private final long jitterMs;
        private final boolean initiallyExtended;

        private boolean initialized;
        private String state;
        private double position;
        private double strokeDurationMs;
        private int extendCount;
        private int retractCount;
        private long movingMs;
        private long stalledMs;

        CylinderDevice(PlcDevice definition, PlcAddress extendOutput, PlcAddress retractOutput, PlcAddress extendedInput,
                PlcAddress retractedInput, DeterministicRng rng) {
            super(definition, rng);
            this.extendOutput = extendOutput;
            this.retractOutput = retractOutput;
            this.extendedInput = extendedInput;
            this.retractedInput = retractedInput;
            this.strokeMs = definition.strokeMs();
            this.retractMs = definition.retractMs() != null ? definition.retractMs() : strokeMs;
            this.jitterMs = definition.strokeJitterMs() != null ? definition.strokeJitterMs() : 0L;
            this.initiallyExtended = "EXTENDED".equals(definition.initialPosition());
        }

        @Override
        void update(long tMs, long dtMs, PlcMemory memory, Listener listener) {
            if (!initialized) {
                initialized = true;
                position = initiallyExtended ? 1.0 : 0.0;
                state = initiallyExtended ? EXTENDED : RETRACTED;
                writeSensors(memory, listener, tMs);
                listener.plantStateChanged(tMs, id, state);
                return;
            }
            boolean extend = memory.readBit(extendOutput);
            boolean retract = retractOutput != null && memory.readBit(retractOutput);
            String previous = state;
            String next = state;
            if (extend == retract) {
                // both valves energised or both off: hold position; mid-stroke is a stall
                if (position <= EPSILON) {
                    position = 0.0;
                    next = RETRACTED;
                } else if (position >= 1.0 - EPSILON) {
                    position = 1.0;
                    next = EXTENDED;
                } else {
                    next = STALLED;
                    stalledMs += dtMs;
                }
            } else if (extend) {
                if (position >= 1.0 - EPSILON) {
                    position = 1.0;
                    next = EXTENDED;
                } else {
                    next = EXTENDING;
                    if (!EXTENDING.equals(previous)) {
                        strokeDurationMs = jittered(strokeMs, jitterMs, 1);
                    }
                    if (dtMs > 0) {
                        position = Math.min(1.0, position + dtMs / strokeDurationMs);
                        movingMs += dtMs;
                    }
                    if (position >= 1.0 - EPSILON) {
                        position = 1.0;
                        next = EXTENDED;
                        extendCount++;
                    }
                }
            } else {
                if (position <= EPSILON) {
                    position = 0.0;
                    next = RETRACTED;
                } else {
                    next = RETRACTING;
                    if (!RETRACTING.equals(previous)) {
                        strokeDurationMs = jittered(retractMs, jitterMs, 1);
                    }
                    if (dtMs > 0) {
                        position = Math.max(0.0, position - dtMs / strokeDurationMs);
                        movingMs += dtMs;
                    }
                    if (position <= EPSILON) {
                        position = 0.0;
                        next = RETRACTED;
                        retractCount++;
                    }
                }
            }
            state = next;
            writeSensors(memory, listener, tMs);
            if (!state.equals(previous)) {
                listener.plantStateChanged(tMs, id, state);
            }
        }

        private void writeSensors(PlcMemory memory, Listener listener, long tMs) {
            writeBit(memory, listener, tMs, retractedInput, position <= 0.0);
            writeBit(memory, listener, tMs, extendedInput, position >= 1.0);
        }

        @Override
        PlcPlantStats stats() {
            return new PlcPlantStats(id, kind, state, extendCount, retractCount, movingMs, stalledMs,
                    null, null, null, null, null, null, null);
        }
    }

    private static final class VisionStationDevice extends DeviceRuntime {
        private static final String IDLE = "IDLE";
        private static final String BUSY = "BUSY";
        private static final String PASS = "PASS";
        private static final String NG = "NG";

        private final PlcAddress triggerOutput;
        private final PlcAddress passBit;
        private final PlcAddress ngBit;
        private final long inspectionMs;
        private final long jitterMs;
        private final double passProbability;

        private boolean initialized;
        private String state;
        private long elapsedMs;
        private long durationMs;
        private int inspections;
        private int passed;
        private int rejected;
        private long busyMs;

        VisionStationDevice(PlcDevice definition, PlcAddress triggerOutput, PlcAddress passBit, PlcAddress ngBit,
                DeterministicRng rng) {
            super(definition, rng);
            this.triggerOutput = triggerOutput;
            this.passBit = passBit;
            this.ngBit = ngBit;
            this.inspectionMs = definition.inspectionMs();
            this.jitterMs = definition.inspectionJitterMs() != null ? definition.inspectionJitterMs() : 0L;
            this.passProbability = definition.passProbability() != null ? definition.passProbability() : 1.0;
        }

        @Override
        void update(long tMs, long dtMs, PlcMemory memory, Listener listener) {
            if (!initialized) {
                initialized = true;
                state = IDLE;
                writeBit(memory, listener, tMs, passBit, false);
                writeBit(memory, listener, tMs, ngBit, false);
                listener.plantStateChanged(tMs, id, IDLE);
                return;
            }
            boolean trigger = memory.readBit(triggerOutput);
            if (!trigger) {
                if (!IDLE.equals(state)) {
                    writeBit(memory, listener, tMs, passBit, false);
                    writeBit(memory, listener, tMs, ngBit, false);
                    state = IDLE;
                    elapsedMs = 0;
                    listener.plantStateChanged(tMs, id, IDLE);
                }
                return;
            }
            if (IDLE.equals(state)) {
                state = BUSY;
                elapsedMs = 0;
                durationMs = jittered(inspectionMs, jitterMs, 0);
                listener.plantStateChanged(tMs, id, BUSY);
                if (durationMs <= 0) {
                    complete(memory, listener, tMs);
                }
            } else if (BUSY.equals(state)) {
                elapsedMs += dtMs;
                busyMs += dtMs;
                if (elapsedMs >= durationMs) {
                    complete(memory, listener, tMs);
                }
            }
            // PASS / NG stay latched (and result bits held) while the trigger remains true.
        }

        private void complete(PlcMemory memory, Listener listener, long tMs) {
            boolean pass = rng.nextDouble() < passProbability;
            writeBit(memory, listener, tMs, passBit, pass);
            writeBit(memory, listener, tMs, ngBit, !pass);
            inspections++;
            if (pass) {
                passed++;
                state = PASS;
            } else {
                rejected++;
                state = NG;
            }
            listener.plantStateChanged(tMs, id, state);
        }

        @Override
        PlcPlantStats stats() {
            Double yieldRate = inspections == 0 ? null : passed / (double) inspections;
            return new PlcPlantStats(id, kind, state, null, null, null, null, inspections, passed, rejected,
                    yieldRate, busyMs, null, null);
        }
    }

    private static final class ConveyorDevice extends DeviceRuntime {
        private static final String STOPPED = "STOPPED";
        private static final String RUNNING = "RUNNING";

        private final PlcAddress runOutput;
        private final PlcAddress partSensor;
        private final long spacingMs;
        private final long presentMs;
        private final long offsetMs;

        private boolean initialized;
        private String state;
        private long elapsedMs;
        private int partsDetected;
        private long runningMs;

        ConveyorDevice(PlcDevice definition, PlcAddress runOutput, PlcAddress partSensor, DeterministicRng rng) {
            super(definition, rng);
            this.runOutput = runOutput;
            this.partSensor = partSensor;
            this.spacingMs = definition.spacingMs();
            this.presentMs = definition.presentMs();
            this.offsetMs = definition.offsetMs() != null ? definition.offsetMs() : 0L;
        }

        @Override
        void update(long tMs, long dtMs, PlcMemory memory, Listener listener) {
            if (!initialized) {
                initialized = true;
                state = STOPPED;
                writeBit(memory, listener, tMs, partSensor, false);
                listener.plantStateChanged(tMs, id, STOPPED);
                return;
            }
            boolean run = memory.readBit(runOutput);
            if (!run) {
                writeBit(memory, listener, tMs, partSensor, false);
                if (!STOPPED.equals(state)) {
                    state = STOPPED;
                    elapsedMs = 0;
                    listener.plantStateChanged(tMs, id, STOPPED);
                }
                return;
            }
            if (!RUNNING.equals(state)) {
                state = RUNNING;
                elapsedMs = 0;
                listener.plantStateChanged(tMs, id, RUNNING);
            }
            elapsedMs += dtMs;
            runningMs += dtMs;
            long active = elapsedMs - offsetMs;
            boolean sense = active >= 0 && (active % spacingMs) < presentMs;
            boolean wasPresent = memory.readBit(partSensor);
            if (sense && !wasPresent) {
                partsDetected++;
            }
            writeBit(memory, listener, tMs, partSensor, sense);
        }

        @Override
        PlcPlantStats stats() {
            return new PlcPlantStats(id, kind, state, null, null, null, null, null, null, null, null, null,
                    partsDetected, runningMs);
        }
    }

    private final List<DeviceRuntime> devices;
    private final List<PlcAddress> addresses;

    /**
     * Compiles a validated plant definition.
     *
     * @param definition   validated plant block
     * @param streamPrefix program id (or scenario name) used as the RNG stream key
     */
    public PlcPlantEngine(PlcPlant definition, String streamPrefix) {
        int seed = definition.seed() == null ? 0 : definition.seed();
        List<DeviceRuntime> runtimeDevices = new ArrayList<>();
        List<PlcAddress> referenced = new ArrayList<>();
        for (PlcDevice device : definition.devices()) {
            DeterministicRng rng = DeterministicRng.forStream(streamPrefix, seed, "plant:" + device.id());
            switch (device.kind()) {
                case PlcDevice.KIND_CYLINDER -> {
                    PlcAddress extend = PlcAddress.parse(device.extendOutput());
                    PlcAddress retract = device.retractOutput() == null ? null : PlcAddress.parse(device.retractOutput());
                    PlcAddress extended = PlcAddress.parse(device.extendedInput());
                    PlcAddress retracted = PlcAddress.parse(device.retractedInput());
                    referenced.add(extend);
                    if (retract != null) {
                        referenced.add(retract);
                    }
                    referenced.add(extended);
                    referenced.add(retracted);
                    runtimeDevices.add(new CylinderDevice(device, extend, retract, extended, retracted, rng));
                }
                case PlcDevice.KIND_VISION_STATION -> {
                    PlcAddress trigger = PlcAddress.parse(device.triggerOutput());
                    PlcAddress pass = PlcAddress.parse(device.passBit());
                    PlcAddress ng = PlcAddress.parse(device.ngBit());
                    referenced.add(trigger);
                    referenced.add(pass);
                    referenced.add(ng);
                    runtimeDevices.add(new VisionStationDevice(device, trigger, pass, ng, rng));
                }
                case PlcDevice.KIND_CONVEYOR -> {
                    PlcAddress run = PlcAddress.parse(device.runOutput());
                    PlcAddress sensor = PlcAddress.parse(device.partSensor());
                    referenced.add(run);
                    referenced.add(sensor);
                    runtimeDevices.add(new ConveyorDevice(device, run, sensor, rng));
                }
                default -> throw new IllegalStateException("unexpected device kind " + device.kind());
            }
        }
        this.devices = List.copyOf(runtimeDevices);
        this.addresses = List.copyOf(referenced);
    }

    /** Every PLC bit address read or written by the plant devices. */
    public List<PlcAddress> addresses() {
        return addresses;
    }

    /**
     * Advances all devices by one scan step. {@code tMs} is the scan time and {@code dtMs} the
     * time since the previous scan (0 on the first scan, which only initialises device states).
     */
    public void update(long tMs, long dtMs, PlcMemory memory, Listener listener) {
        for (DeviceRuntime device : devices) {
            device.update(tMs, dtMs, memory, listener);
        }
    }

    /** Per-device statistics in definition order. */
    public List<PlcPlantStats> stats() {
        return devices.stream().map(DeviceRuntime::stats).toList();
    }

    /** Aggregate KPIs over all plant devices. */
    public PlcKpis kpis() {
        int cylindersExtended = 0;
        int cylindersRetracted = 0;
        long cylinderMovingMs = 0;
        long cylinderStalledMs = 0;
        int inspections = 0;
        int passed = 0;
        int rejected = 0;
        long visionBusyMs = 0;
        int partsDetected = 0;
        long conveyorRunningMs = 0;
        for (DeviceRuntime device : devices) {
            PlcPlantStats stats = device.stats();
            switch (stats.kind()) {
                case PlcDevice.KIND_CYLINDER -> {
                    cylindersExtended += stats.extendCount();
                    cylindersRetracted += stats.retractCount();
                    cylinderMovingMs += stats.movingMs();
                    cylinderStalledMs += stats.stalledMs();
                }
                case PlcDevice.KIND_VISION_STATION -> {
                    inspections += stats.inspections();
                    passed += stats.passCount();
                    rejected += stats.ngCount();
                    visionBusyMs += stats.busyMs();
                }
                case PlcDevice.KIND_CONVEYOR -> {
                    partsDetected += stats.partsDetected();
                    conveyorRunningMs += stats.runningMs();
                }
                default -> {
                    // unreachable for validated plants
                }
            }
        }
        Double yieldRate = inspections == 0 ? null : passed / (double) inspections;
        return new PlcKpis(cylindersExtended, cylindersRetracted, cylinderMovingMs, cylinderStalledMs, inspections,
                passed, rejected, yieldRate, visionBusyMs, partsDetected, conveyorRunningMs);
    }
}
