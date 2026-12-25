package com.virtualpath.sim.scenario;

/**
 * Raised when a scenario cannot be written to or read from the backing storage (HTTP 500).
 */
public class ScenarioStorageException extends RuntimeException {

    public ScenarioStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
