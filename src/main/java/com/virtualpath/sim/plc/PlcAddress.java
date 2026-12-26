package com.virtualpath.sim.plc;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parsed S7-style PLC address. Supported canonical forms (an optional leading {@code %} and
 * any letter case are accepted on input):
 * <ul>
 *   <li>{@code DBn.DBBk} — byte {@code k} of data block {@code n} (0..255)</li>
 *   <li>{@code DBn.DBWk} — 16-bit word {@code k} of data block {@code n} (0..65535). Word indexes
 *       match the Vision recipe map ({@code DB1.DBW0..DB1.DBW15} are the 16 recipe words).</li>
 *   <li>{@code DBn.DBDk} — 32-bit double word {@code k} (words {@code 2k} high and {@code 2k+1} low,
 *       0..4294967295)</li>
 *   <li>{@code DBn.DBXk.b} — bit {@code b} (0..7, LSB = 0) of byte {@code k} in data block {@code n}</li>
 *   <li>{@code Mn.b}, {@code In.b}, {@code Qn.b} — bit {@code b} of memory / input / output byte {@code n}
 *       (e.g. {@code M10.0} request, {@code I0.0} start button, {@code Q0.0} coil)</li>
 * </ul>
 * All multi-byte values are stored big-endian (S7 byte order).
 */
public record PlcAddress(Area area, int block, Type type, int index, int bit) {

    public enum Area {
        DB, M, I, Q
    }

    public enum Type {
        BIT, BYTE, WORD, DWORD
    }

    public static final int MAX_BLOCK = 65_535;
    public static final int MAX_DB_WORD_INDEX = 4_095;
    public static final int MAX_DB_BYTE_INDEX = 8_191;
    public static final int MAX_DB_DWORD_INDEX = 2_047;
    public static final int MAX_BIT_BYTE_INDEX = 1_023;

    private static final Pattern DB_PATTERN =
            Pattern.compile("^%?DB(\\d+)\\.DB([BWDX])(\\d+)(?:\\.(\\d+))?$");
    private static final Pattern BIT_PATTERN = Pattern.compile("^%?([MIQ])(\\d+)\\.(\\d+)$");

    /**
     * Parses an address such as {@code DB1.DBW0}, {@code DB1.DBX0.0}, {@code M10.0} or {@code Q0.0}.
     *
     * @throws IllegalArgumentException when the text is not a supported address
     */
    public static PlcAddress parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(
                    "Address must not be blank. Expected DBn.DBBk, DBn.DBWk, DBn.DBDk, DBn.DBXk.b or Mn.b, In.b, Qn.b.");
        }
        String normalized = text.trim().toUpperCase(Locale.ROOT);
        Matcher db = DB_PATTERN.matcher(normalized);
        if (db.matches()) {
            int block;
            int index;
            int bit = 0;
            try {
                block = Integer.parseInt(db.group(1));
                index = Integer.parseInt(db.group(3));
                if (db.group(4) != null) {
                    bit = Integer.parseInt(db.group(4));
                }
            } catch (NumberFormatException ex) {
                throw invalid(text, "numeric part is out of range");
            }
            if (block < 1 || block > MAX_BLOCK) {
                throw invalid(text, "data block must be 1.." + MAX_BLOCK);
            }
            if (index < 0) {
                throw invalid(text, "index must not be negative");
            }
            String code = db.group(2);
            if (code.equals("X")) {
                if (db.group(4) == null) {
                    throw invalid(text, "DBX requires a bit number (DBn.DBXk.b)");
                }
                if (index > MAX_DB_BYTE_INDEX) {
                    throw invalid(text, "byte index must be 0.." + MAX_DB_BYTE_INDEX);
                }
                checkBit(text, bit);
                return new PlcAddress(Area.DB, block, Type.BIT, index, bit);
            }
            if (db.group(4) != null) {
                throw invalid(text, "only DBX addresses carry a bit number");
            }
            return switch (code) {
                case "B" -> {
                    if (index > MAX_DB_BYTE_INDEX) {
                        throw invalid(text, "byte index must be 0.." + MAX_DB_BYTE_INDEX);
                    }
                    yield new PlcAddress(Area.DB, block, Type.BYTE, index, 0);
                }
                case "W" -> {
                    if (index > MAX_DB_WORD_INDEX) {
                        throw invalid(text, "word index must be 0.." + MAX_DB_WORD_INDEX);
                    }
                    yield new PlcAddress(Area.DB, block, Type.WORD, index, 0);
                }
                case "D" -> {
                    if (index > MAX_DB_DWORD_INDEX) {
                        throw invalid(text, "double-word index must be 0.." + MAX_DB_DWORD_INDEX);
                    }
                    yield new PlcAddress(Area.DB, block, Type.DWORD, index, 0);
                }
                default -> throw invalid(text, "unsupported data block type");
            };
        }
        Matcher bits = BIT_PATTERN.matcher(normalized);
        if (bits.matches()) {
            int index;
            int bit;
            try {
                index = Integer.parseInt(bits.group(2));
                bit = Integer.parseInt(bits.group(3));
            } catch (NumberFormatException ex) {
                throw invalid(text, "numeric part is out of range");
            }
            if (index > MAX_BIT_BYTE_INDEX) {
                throw invalid(text, "byte index must be 0.." + MAX_BIT_BYTE_INDEX);
            }
            checkBit(text, bit);
            Area area = switch (bits.group(1)) {
                case "M" -> Area.M;
                case "I" -> Area.I;
                default -> Area.Q;
            };
            return new PlcAddress(area, 0, Type.BIT, index, bit);
        }
        throw invalid(text, "unrecognised format");
    }

    private static void checkBit(String text, int bit) {
        if (bit < 0 || bit > 7) {
            throw invalid(text, "bit number must be 0..7");
        }
    }

    private static IllegalArgumentException invalid(String text, String reason) {
        return new IllegalArgumentException("Invalid PLC address '" + text + "': " + reason
                + ". Expected DBn.DBBk, DBn.DBWk, DBn.DBDk, DBn.DBXk.b or Mn.b, In.b, Qn.b.");
    }

    public boolean isBit() {
        return type == Type.BIT;
    }

    /** {@code true} when a rung output may write this bit (Q, M or DBX; inputs I are read-only). */
    public boolean isProgramWritableBit() {
        return isBit() && area != Area.I;
    }

    /** {@code true} when a timed scenario event may set/clear/pulse this bit (I, M or DBX; never Q). */
    public boolean isExternallyWritableBit() {
        return isBit() && area != Area.Q;
    }

    /** {@code true} for numeric data block operands that {@code WRITE_VALUE} can target. */
    public boolean isDbNumeric() {
        return area == Area.DB && type != Type.BIT;
    }

    /** Largest unsigned value representable by a numeric data block operand (0 for bit addresses). */
    public long maxValue() {
        return switch (type) {
            case BIT -> 0L;
            case BYTE -> 255L;
            case WORD -> 65_535L;
            case DWORD -> 4_294_967_295L;
        };
    }

    /** Canonical upper-case spelling of this address, e.g. {@code DB1.DBW0} or {@code M10.0}. */
    public String canonical() {
        if (area == Area.DB) {
            String prefix = "DB" + block + ".DB";
            return switch (type) {
                case BIT -> prefix + "X" + index + "." + bit;
                case BYTE -> prefix + "B" + index;
                case WORD -> prefix + "W" + index;
                case DWORD -> prefix + "D" + index;
            };
        }
        return area.name() + index + "." + bit;
    }
}
