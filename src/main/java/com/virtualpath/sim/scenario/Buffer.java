package com.virtualpath.sim.scenario;

import jakarta.validation.Valid;

/**
 * Optional inbound and outbound buffers of a station.
 */
public record Buffer(
        @Valid BufferCapacity in,
        @Valid BufferCapacity out) {
}
