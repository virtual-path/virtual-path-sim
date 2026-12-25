package com.virtualpath.sim.run;

/**
 * Raised when an event stream filter parameter is semantically invalid (HTTP 400,
 * {@code INVALID_EVENT_FILTER}).
 */
public class EventFilterException extends RuntimeException {

    public EventFilterException(String message) {
        super(message);
    }
}
