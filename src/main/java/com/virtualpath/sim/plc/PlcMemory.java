package com.virtualpath.sim.plc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Byte-addressed PLC memory image: data blocks (grown on demand, big-endian), memory bits M,
 * process-image inputs I and outputs Q. Data block word {@code k} occupies bytes {@code 2k}
 * (high) and {@code 2k+1} (low); double word {@code k} occupies words {@code 2k} (high) and
 * {@code 2k+1} (low).
 *
 * <p>Every byte ever addressed in a data block is tracked, so a snapshot returns exactly the
 * words up to the highest word touched (e.g. writing {@code DB1.DBW0..DB1.DBW15} yields 16
 * words). Storage is still allocated in whole blocks and never exposed.
 */
public final class PlcMemory {

    /** Initial size of a data block in bytes (grown on demand). */
    public static final int DEFAULT_BLOCK_BYTES = 64;
    /** Initial size of the M / I / Q bit areas in bytes (32 bytes = 256 bits, matching Vision). */
    public static final int DEFAULT_BIT_AREA_BYTES = 32;

    private final TreeMap<Integer, byte[]> blocks = new TreeMap<>();
    private final TreeMap<Integer, Integer> touchedBytes = new TreeMap<>();
    private byte[] memory = new byte[DEFAULT_BIT_AREA_BYTES];
    private byte[] inputs = new byte[DEFAULT_BIT_AREA_BYTES];
    private byte[] outputs = new byte[DEFAULT_BIT_AREA_BYTES];

    public boolean readBit(PlcAddress address) {
        if (!address.isBit()) {
            throw new IllegalArgumentException("Not a bit address: " + address.canonical());
        }
        if (address.area() == PlcAddress.Area.DB) {
            byte[] block = ensureBlock(address.block(), address.index() + 1);
            touch(address.block(), address.index() + 1);
            return ((block[address.index()] >> address.bit()) & 1) != 0;
        }
        byte[] area = bitArea(address.area(), address.index(), false);
        return ((area[address.index()] >> address.bit()) & 1) != 0;
    }

    public void writeBit(PlcAddress address, boolean value) {
        if (!address.isBit()) {
            throw new IllegalArgumentException("Not a bit address: " + address.canonical());
        }
        if (address.area() == PlcAddress.Area.DB) {
            byte[] block = ensureBlock(address.block(), address.index() + 1);
            touch(address.block(), address.index() + 1);
            setBit(block, address.index(), address.bit(), value);
            return;
        }
        byte[] area = bitArea(address.area(), address.index(), true);
        setBit(area, address.index(), address.bit(), value);
    }

    public int readByte(int block, int byteIndex) {
        byte[] bytes = ensureBlock(block, byteIndex + 1);
        touch(block, byteIndex + 1);
        return bytes[byteIndex] & 0xFF;
    }

    public void writeByte(int block, int byteIndex, int value) {
        byte[] bytes = ensureBlock(block, byteIndex + 1);
        touch(block, byteIndex + 1);
        bytes[byteIndex] = (byte) (value & 0xFF);
    }

    public int readWord(int block, int wordIndex) {
        byte[] bytes = ensureBlock(block, wordIndex * 2 + 2);
        touch(block, wordIndex * 2 + 2);
        return readWord(bytes, wordIndex * 2);
    }

    public void writeWord(int block, int wordIndex, int value) {
        byte[] bytes = ensureBlock(block, wordIndex * 2 + 2);
        touch(block, wordIndex * 2 + 2);
        int offset = wordIndex * 2;
        bytes[offset] = (byte) ((value >> 8) & 0xFF);
        bytes[offset + 1] = (byte) (value & 0xFF);
    }

    public long readDWord(int block, int dwordIndex) {
        byte[] bytes = ensureBlock(block, dwordIndex * 4 + 4);
        touch(block, dwordIndex * 4 + 4);
        int offset = dwordIndex * 4;
        long value = 0;
        for (int i = 0; i < 4; i++) {
            value = (value << 8) | (bytes[offset + i] & 0xFFL);
        }
        return value;
    }

    public void writeDWord(int block, int dwordIndex, long value) {
        byte[] bytes = ensureBlock(block, dwordIndex * 4 + 4);
        touch(block, dwordIndex * 4 + 4);
        int offset = dwordIndex * 4;
        for (int i = 0; i < 4; i++) {
            bytes[offset + i] = (byte) ((value >> (8 * (3 - i))) & 0xFF);
        }
    }

    /** Reads a numeric data block operand (BYTE, WORD or DWORD). */
    public long readNumeric(PlcAddress address) {
        if (address.area() != PlcAddress.Area.DB || address.isBit()) {
            throw new IllegalArgumentException("Not a numeric DB address: " + address.canonical());
        }
        return switch (address.type()) {
            case BYTE -> readByte(address.block(), address.index());
            case WORD -> readWord(address.block(), address.index());
            case DWORD -> readDWord(address.block(), address.index());
            case BIT -> throw new IllegalStateException("unreachable");
        };
    }

    /** Writes a numeric data block operand (BYTE, WORD or DWORD). */
    public void writeNumeric(PlcAddress address, long value) {
        if (address.area() != PlcAddress.Area.DB || address.isBit()) {
            throw new IllegalArgumentException("Not a numeric DB address: " + address.canonical());
        }
        switch (address.type()) {
            case BYTE -> writeByte(address.block(), address.index(), (int) value);
            case WORD -> writeWord(address.block(), address.index(), (int) value);
            case DWORD -> writeDWord(address.block(), address.index(), value);
            case BIT -> throw new IllegalStateException("unreachable");
        }
    }

    /** Data block ids touched so far, ascending. */
    public List<Integer> dataBlockIds() {
        return new ArrayList<>(blocks.keySet());
    }

    /**
     * Returns the 16-bit words of a data block (big-endian) up to the highest word touched,
     * padded with a zero byte when an odd number of bytes was touched. An untouched block
     * yields an empty list.
     */
    public List<Integer> words(int block) {
        byte[] bytes = blocks.get(block);
        Integer touched = touchedBytes.get(block);
        if (bytes == null || touched == null) {
            return List.of();
        }
        int limit = Math.min(touched, bytes.length);
        int wordCount = (limit + 1) / 2;
        List<Integer> words = new ArrayList<>(wordCount);
        for (int i = 0; i < wordCount; i++) {
            int hi = i * 2 < limit ? bytes[i * 2] & 0xFF : 0;
            int lo = i * 2 + 1 < limit ? bytes[i * 2 + 1] & 0xFF : 0;
            words.add((hi << 8) | lo);
        }
        return List.copyOf(words);
    }

    /**
     * Returns a copy of every touched data block as {@code DB<block>} to 16-bit word list.
     */
    public Map<String, List<Integer>> dataBlockSnapshot() {
        Map<String, List<Integer>> snapshot = new TreeMap<>();
        for (Integer block : blocks.keySet()) {
            snapshot.put("DB" + block, words(block));
        }
        return snapshot;
    }

    private void touch(int block, int byteCount) {
        touchedBytes.merge(block, byteCount, Math::max);
    }

    private byte[] bitArea(PlcAddress.Area area, int byteIndex, boolean grow) {
        switch (area) {
            case M -> {
                memory = ensureArea(memory, byteIndex + 1, grow);
                return memory;
            }
            case I -> {
                inputs = ensureArea(inputs, byteIndex + 1, grow);
                return inputs;
            }
            case Q -> {
                outputs = ensureArea(outputs, byteIndex + 1, grow);
                return outputs;
            }
            default -> throw new IllegalArgumentException("Not a bit area: " + area);
        }
    }

    private static byte[] ensureArea(byte[] area, int minimum, boolean grow) {
        if (area.length >= minimum) {
            return area;
        }
        if (!grow) {
            return Arrays.copyOf(area, minimum);
        }
        int capacity = area.length;
        while (capacity < minimum) {
            capacity *= 2;
        }
        return Arrays.copyOf(area, capacity);
    }

    private byte[] ensureBlock(int block, int minimumBytes) {
        byte[] bytes = blocks.get(block);
        if (bytes == null) {
            int capacity = Math.max(DEFAULT_BLOCK_BYTES, minimumBytes);
            bytes = new byte[roundUpEven(capacity)];
            blocks.put(block, bytes);
            return bytes;
        }
        if (bytes.length < minimumBytes) {
            int capacity = bytes.length;
            while (capacity < minimumBytes) {
                capacity *= 2;
            }
            bytes = Arrays.copyOf(bytes, roundUpEven(capacity));
            blocks.put(block, bytes);
        }
        return bytes;
    }

    private static int roundUpEven(int value) {
        return (value + 1) & ~1;
    }

    private static int readWord(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static void setBit(byte[] bytes, int byteIndex, int bit, boolean value) {
        if (value) {
            bytes[byteIndex] = (byte) (bytes[byteIndex] | (1 << bit));
        } else {
            bytes[byteIndex] = (byte) (bytes[byteIndex] & ~(1 << bit));
        }
    }
}
