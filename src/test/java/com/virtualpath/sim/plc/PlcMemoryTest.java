package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PlcMemoryTest {

    private static final PlcAddress I0_0 = PlcAddress.parse("I0.0");
    private static final PlcAddress I0_7 = PlcAddress.parse("I0.7");
    private static final PlcAddress Q0_0 = PlcAddress.parse("Q0.0");
    private static final PlcAddress M10_0 = PlcAddress.parse("M10.0");
    private static final PlcAddress M10_1 = PlcAddress.parse("M10.1");
    private static final PlcAddress M10_7 = PlcAddress.parse("M10.7");

    @Test
    void bitAreasAreIndependentAndBitZeroIsLeastSignificant() {
        PlcMemory memory = new PlcMemory();
        memory.writeBit(I0_0, true);
        memory.writeBit(I0_7, true);
        memory.writeBit(M10_0, true);
        memory.writeBit(M10_1, true);
        memory.writeBit(M10_7, true);
        memory.writeBit(Q0_0, true);

        assertTrue(memory.readBit(I0_0));
        assertTrue(memory.readBit(I0_7));
        assertTrue(memory.readBit(M10_0));
        assertTrue(memory.readBit(M10_1));
        assertTrue(memory.readBit(M10_7));
        assertTrue(memory.readBit(Q0_0));
        assertFalse(memory.readBit(PlcAddress.parse("Q0.1")));
        assertFalse(memory.readBit(PlcAddress.parse("I0.1")));

        memory.writeBit(M10_1, false);
        assertFalse(memory.readBit(M10_1));
        assertTrue(memory.readBit(M10_0));
        assertTrue(memory.readBit(M10_7));
    }

    @Test
    void wordsAndDoubleWordsUseBigEndianAndTrackTouchedExtent() {
        PlcMemory memory = new PlcMemory();
        memory.writeWord(1, 15, 0xABCD);
        assertEquals(16, memory.words(1).size());
        assertEquals(0, memory.words(1).get(0));
        assertEquals(0xABCD, memory.words(1).get(15));

        memory.writeWord(3, 0, 0x1234);
        memory.writeWord(3, 1, 0x5678);
        assertEquals(0x12345678L, memory.readDWord(3, 0));
        memory.writeDWord(4, 1, 0xA1B2C3D4L);
        assertEquals(List.of(0, 0, 0xA1B2, 0xC3D4), memory.words(4));
        assertEquals(0xA1B2C3D4L, memory.readDWord(4, 1));

        memory.writeByte(5, 3, 0x7F);
        assertEquals(List.of(0, 0x007F), memory.words(5));
        assertEquals(0x7F, memory.readByte(5, 3));
    }

    @Test
    void dataBlockBitsShareBytesWithWordsAndSnapshotIsSorted() {
        PlcMemory memory = new PlcMemory();
        memory.writeWord(2, 0, 0x8001);
        assertFalse(memory.readBit(PlcAddress.parse("DB2.DBX0.0")));
        assertTrue(memory.readBit(PlcAddress.parse("DB2.DBX0.7")));
        assertTrue(memory.readBit(PlcAddress.parse("DB2.DBX1.0")));
        memory.writeBit(PlcAddress.parse("DB1.DBX1.3"), true);
        assertEquals(0x08, memory.readByte(1, 1));
        assertEquals(0x0008, memory.words(1).get(0));

        Map<String, List<Integer>> snapshot = memory.dataBlockSnapshot();
        assertEquals(List.of("DB1", "DB2"), List.copyOf(snapshot.keySet()));
        assertEquals(List.of(0x0008), snapshot.get("DB1"));
        assertEquals(List.of(0x8001), snapshot.get("DB2"));
    }

    @Test
    void untouchedBlocksAndGrownAreasWork() {
        PlcMemory memory = new PlcMemory();
        assertTrue(memory.words(9).isEmpty());
        assertTrue(memory.dataBlockSnapshot().isEmpty());

        // Byte 40 is beyond the default 32-byte M area.
        PlcAddress m40 = PlcAddress.parse("M40.3");
        memory.writeBit(m40, true);
        assertTrue(memory.readBit(m40));
        assertFalse(memory.readBit(PlcAddress.parse("M0.3")));

        // Word 100 is beyond the default 64-byte block.
        memory.writeWord(7, 100, 0xBEEF);
        assertEquals(101, memory.words(7).size());
        assertEquals(0xBEEF, memory.readWord(7, 100));
    }

    @Test
    void rejectsTypeErrors() {
        PlcMemory memory = new PlcMemory();
        assertThrows(IllegalArgumentException.class, () -> memory.readBit(PlcAddress.parse("DB1.DBW0")));
        assertThrows(IllegalArgumentException.class, () -> memory.writeBit(PlcAddress.parse("DB1.DBW0"), true));
        assertThrows(IllegalArgumentException.class, () -> memory.readNumeric(PlcAddress.parse("Q0.0")));
        assertThrows(IllegalArgumentException.class, () -> memory.writeNumeric(PlcAddress.parse("DB1.DBX0.0"), 1));
    }
}
