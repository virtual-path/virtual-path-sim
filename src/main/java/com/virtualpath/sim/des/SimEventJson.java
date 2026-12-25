package com.virtualpath.sim.des;

import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Map;

/**
 * Pure Java NDJSON serialiser for {@link SimEvent} lines (SimEvent v1).
 *
 * <p>Writes exactly the allowed SimEvent v1 keys, in schema order, skipping {@code null}
 * optional values. Events are written one JSON object per line separated by {@code '\n'}.</p>
 */
public final class SimEventJson {

    private static final int FLUSH_THRESHOLD = 64 * 1024;

    private SimEventJson() {
    }

    /**
     * Serialises one event as a single JSON line (without trailing newline).
     */
    public static String toLine(SimEvent event) {
        StringBuilder builder = new StringBuilder(160);
        appendLine(builder, event);
        return builder.toString();
    }

    /**
     * Writes all events as NDJSON (each line terminated by {@code '\n'}).
     */
    public static void write(List<SimEvent> events, Writer writer) throws IOException {
        StringBuilder buffer = new StringBuilder(FLUSH_THRESHOLD + 512);
        for (SimEvent event : events) {
            appendLine(buffer, event);
            buffer.append('\n');
            if (buffer.length() >= FLUSH_THRESHOLD) {
                writer.write(buffer.toString());
                buffer.setLength(0);
            }
        }
        if (buffer.length() > 0) {
            writer.write(buffer.toString());
        }
        writer.flush();
    }

    /**
     * Appends one event as a compact JSON object to the builder.
     */
    public static void appendLine(StringBuilder out, SimEvent event) {
        out.append("{\"t\":");
        appendNumber(out, event.t());
        out.append(",\"type\":");
        appendString(out, event.type());
        out.append(",\"entityId\":");
        appendString(out, event.entityId());
        out.append(",\"entityType\":");
        appendString(out, event.entityType());
        if (event.state() != null) {
            out.append(",\"state\":");
            appendString(out, event.state());
        }
        if (event.orderId() != null) {
            out.append(",\"orderId\":");
            appendString(out, event.orderId());
        }
        if (event.productId() != null) {
            out.append(",\"productId\":");
            appendString(out, event.productId());
        }
        if (event.stationId() != null) {
            out.append(",\"stationId\":");
            appendString(out, event.stationId());
        }
        if (event.data() != null) {
            out.append(",\"data\":{");
            boolean first = true;
            for (Map.Entry<String, Object> entry : event.data().entrySet()) {
                if (entry.getValue() == null) {
                    continue;
                }
                if (!first) {
                    out.append(',');
                }
                first = false;
                appendString(out, entry.getKey());
                out.append(':');
                appendValue(out, entry.getValue());
            }
            out.append('}');
        }
        out.append('}');
    }

    private static void appendValue(StringBuilder out, Object value) {
        if (value instanceof Boolean bool) {
            out.append(bool ? "true" : "false");
        } else if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            out.append(value);
        } else if (value instanceof Number number) {
            appendNumber(out, number.doubleValue());
        } else {
            appendString(out, value.toString());
        }
    }

    private static void appendNumber(StringBuilder out, double value) {
        if (!Double.isFinite(value)) {
            out.append("null");
            return;
        }
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            out.append((long) value);
        } else {
            out.append(value);
        }
    }

    private static void appendString(StringBuilder out, String value) {
        if (value == null) {
            out.append("null");
            return;
        }
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
