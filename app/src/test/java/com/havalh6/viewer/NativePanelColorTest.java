package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativePanelColorTest {
    @Test public void parsesOnlySixAsciiDigitsAndMakesTheThemeColorOpaque() {
        assertEquals(0xff000000, NativePanelData.color("#000000", 0));
        assertEquals(0xffffffff, NativePanelData.color("#ffffff", 0));
        assertEquals(0xff1a2b3c, NativePanelData.color("#1a2B3c", 0));
        assertEquals(0xffabcdef, NativePanelData.color("#ABCDEF", 0));
        int fallback = 0x9789abcd;
        for (String invalid : new String[]{null, "", "112233", "+112233", "#123", "#12345678",
                " #123456", "#12345 ", "#12345\n", "#12345G", "#１２３４５６", "#١٢٣٤٥٦"}) {
            assertEquals(String.valueOf(invalid), fallback, NativePanelData.color(invalid, fallback));
        }
    }

    @Test public void matchesThePreviousAsciiContractForEverySingleCharacter() {
        int fallback = 0x9789abcd;
        for (int i = Character.MIN_VALUE; i <= Character.MAX_VALUE; i++) {
            String raw = "#12345" + (char) i;
            int expected = i >= '0' && i <= '9' || i >= 'A' && i <= 'F' || i >= 'a' && i <= 'f'
                    ? 0xff000000 | Integer.parseInt(raw.substring(1), 16) : fallback;
            assertEquals("Character " + i, expected, NativePanelData.color(raw, fallback));
        }
    }
}
