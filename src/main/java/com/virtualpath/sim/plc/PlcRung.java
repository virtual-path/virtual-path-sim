package com.virtualpath.sim.plc;

import java.util.List;

/**
 * One ladder rung. The rung result is:
 * {@code (AND over conditions) AND (parallel is empty OR any branch of parallel is true)},
 * where every branch of {@code parallel} is itself an AND of its conditions.
 * Rungs are evaluated in list order within each scan and outputs take effect immediately, so
 * a later rung can read a coil written by an earlier one in the same scan.
 *
 * @param id         unique rung id
 * @param comment    optional human readable comment
 * @param conditions series contacts (AND); must contain at least one condition
 * @param parallel   optional OR branches; each branch is a non-empty list of series contacts
 * @param output     output action
 */
public record PlcRung(
        String id,
        String comment,
        List<PlcCondition> conditions,
        List<List<PlcCondition>> parallel,
        PlcOutput output) {
}
