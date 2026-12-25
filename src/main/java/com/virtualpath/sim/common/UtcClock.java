package com.virtualpath.sim.common;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;

/**
 * UTC timestamps in the Scenario v1 / ValidationResult v1 format
 * ({@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'}, always ending in {@code Z}).
 */
public final class UtcClock {

    private static final DateTimeFormatter FORMATTER = new DateTimeFormatterBuilder()
            .appendInstant(3)
            .toFormatter();

    private UtcClock() {
    }

    /**
     * Current UTC instant formatted with millisecond precision and a trailing {@code Z}.
     */
    public static String now() {
        return FORMATTER.format(Instant.now());
    }

    /**
     * Formats the given instant with millisecond precision and a trailing {@code Z}.
     */
    public static String format(Instant instant) {
        return FORMATTER.format(instant.atOffset(ZoneOffset.UTC));
    }
}
