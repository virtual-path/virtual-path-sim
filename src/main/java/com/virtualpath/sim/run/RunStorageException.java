package com.virtualpath.sim.run;

/**
 * Raised when run files cannot be written or read (HTTP 500, {@code RUN_STORAGE_ERROR}).
 */
public class RunStorageException extends RuntimeException {

    public RunStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
