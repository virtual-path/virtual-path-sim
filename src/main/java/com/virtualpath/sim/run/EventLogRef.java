package com.virtualpath.sim.run;

/**
 * Reference to the NDJSON event log of one seed of a run.
 *
 * @param seed replication seed
 * @param events number of NDJSON lines in the file
 * @param file file name inside the run directory ({@code events-<seed>.ndjson})
 * @param href download URL relative to the service root
 */
public record EventLogRef(int seed, int events, String file, String href) {
}
