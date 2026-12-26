package com.virtualpath.sim.plc;

import java.util.List;

/**
 * A PLC program: identifier, optional display name and ordered rungs.
 *
 * @param id    program identifier
 * @param name  optional display name
 * @param rungs ordered rungs (1..500)
 */
public record PlcProgram(String id, String name, List<PlcRung> rungs) {
}
