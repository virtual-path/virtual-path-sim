package com.virtualpath.sim.plc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PlcAddressTest {

    @ParameterizedTest
    @CsvSource({
            "DB1.DBW0, DB, 1, WORD, 0, 0, DB1.DBW0",
            "db1.dbw15, DB, 1, WORD, 15, 0, DB1.DBW15",
            "%DB2.DBW7, DB, 2, WORD, 7, 0, DB2.DBW7",
            "DB1.DBB2, DB, 1, BYTE, 2, 0, DB1.DBB2",
            "DB1.DBD4, DB, 1, DWORD, 4, 0, DB1.DBD4",
            "DB1.DBX0.0, DB, 1, BIT, 0, 0, DB1.DBX0.0",
            "%db3.dbx10.7, DB, 3, BIT, 10, 7, DB3.DBX10.7",
            "M10.0, M, 0, BIT, 10, 0, M10.0",
            "m10.4, M, 0, BIT, 10, 4, M10.4",
            "I0.0, I, 0, BIT, 0, 0, I0.0",
            "%Q0.7, Q, 0, BIT, 0, 7, Q0.7"
    })
    void parsesSupportedAddressesAndRoundTripsCanonicalText(String input, String area, int block, String type,
            int index, int bit, String canonical) {
        PlcAddress address = PlcAddress.parse(input);
        assertEquals(PlcAddress.Area.valueOf(area), address.area());
        assertEquals(block, address.block());
        assertEquals(PlcAddress.Type.valueOf(type), address.type());
        assertEquals(index, address.index());
        assertEquals(bit, address.bit());
        assertEquals(canonical, address.canonical());
        assertEquals(address, PlcAddress.parse(address.canonical()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "Q0", "Q0.8", "Q0.x", "I-1.0", "X0.0", "M10", "M10.0.1", "M1024.0",
            "DB0.DBW0", "DB1.DBW", "DB1.DBW4096", "DB1.DBB8192", "DB1.DBD2048", "DB1.DBX0", "DB1.DBX0.8",
            "DB1.DBX8192.0", "DB1.DBW0.0", "DB1.DBB2.1", "DB1.DBQ0", "DB1.DBW0x", "DB65536.DBW0"
    })
    void rejectsMalformedOrOutOfRangeAddresses(String input) {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> PlcAddress.parse(input));
        assertTrue(ex.getMessage().contains("Expected DBn.DBBk"), ex.getMessage());
    }

    @Test
    void rejectsNullAddress() {
        assertThrows(IllegalArgumentException.class, () -> PlcAddress.parse(null));
    }

    @Test
    void classifiesWritabilityAndValueRanges() {
        PlcAddress q = PlcAddress.parse("Q0.0");
        PlcAddress m = PlcAddress.parse("M10.1");
        PlcAddress i = PlcAddress.parse("I0.0");
        PlcAddress dbx = PlcAddress.parse("DB1.DBX0.1");
        PlcAddress word = PlcAddress.parse("DB1.DBW0");

        assertTrue(q.isBit());
        assertTrue(q.isProgramWritableBit());
        assertFalse(q.isExternallyWritableBit());
        assertFalse(q.isDbNumeric());

        assertTrue(m.isProgramWritableBit());
        assertTrue(m.isExternallyWritableBit());

        assertTrue(i.isBit());
        assertFalse(i.isProgramWritableBit());
        assertTrue(i.isExternallyWritableBit());

        assertTrue(dbx.isProgramWritableBit());
        assertTrue(dbx.isExternallyWritableBit());

        assertFalse(word.isBit());
        assertFalse(word.isProgramWritableBit());
        assertFalse(word.isExternallyWritableBit());
        assertTrue(word.isDbNumeric());
        assertEquals(65_535L, word.maxValue());
        assertEquals(255L, PlcAddress.parse("DB1.DBB0").maxValue());
        assertEquals(4_294_967_295L, PlcAddress.parse("DB1.DBD0").maxValue());
        assertEquals(0L, q.maxValue());
    }
}
