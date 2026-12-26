package com.virtualpath.sim.plc;

import java.util.List;

/**
 * Optional closed-loop plant model of a {@link PlcScenario}. When present, the listed devices are
 * simulated by {@link PlcPlant} on every scan: they read PLC output bits and drive PLC input /
 * result bits, replacing hand-timed sensor events. Timed {@link PlcEvent}s may still be used for
 * pushbuttons, resets and external stimuli.
 *
 * @param seed    optional non-negative seed for jitter and pass/NG decisions (default 0). Each
 *                device derives its own stream from {@code (program.id, seed, "plant:" + device.id)}
 *                using the DES {@link com.virtualpath.sim.des.DeterministicRng}, so results are
 *                independent of device order and stable across JVMs.
 * @param devices plant devices (1..100); device ids are unique and every bit written by a device
 *                (sensor / result bits) must be owned by that device only.
 */
public record PlcPlant(
        Integer seed,
        List<PlcDevice> devices) {
}
