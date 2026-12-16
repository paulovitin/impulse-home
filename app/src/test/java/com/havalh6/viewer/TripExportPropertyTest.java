package com.havalh6.viewer;

import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.LinkedHashSet;

import static org.junit.Assert.*;

public class TripExportPropertyTest {
    @Test public void selectionsDiscardInvalidIdsAndPreserveFirstOccurrence() {
        assertEquals(Collections.emptySet(), TripExport.parseStarts(null));
        Random random = new Random(0x792035a);
        for (int run = 0; run < 32; run++) {
            Set<Long> selected = new LinkedHashSet<>();
            StringBuilder input = new StringBuilder("0, ,error,9223372036854775808");
            for (int i = 0; i < 40; i++) {
                long id = random.nextInt(16) - 4;
                if (id > 0) selected.add(id);
                input.append(", ").append(id);
            }
            assertArrayEquals(selected.toArray(), TripExport.parseStarts(input.toString()).toArray());
        }
    }

    @Test public void theSharedPageAndEveryDownloadUseTheSameSelectionAndClock() throws Exception {
        SimpleDateFormat local = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        for (long t : new long[]{1, 999, 1000, 86_400_000, 1_500_000_000_000L}) {
            String stem = TripExport.fileStem(t);
            String clock = TripExport.localTime(t);
            assertEquals(t - t % 1000, local.parse(clock).getTime());
            assertEquals("viagens-" + clock.replace("-", "").replace(":", "").replace(' ', '-'), stem);
            for (String ext : new String[]{"zip", "csv", "json"}) {
                String file = stem + "." + ext;
                // The token and the query are TripLink's to check (TripLinkTest.onlyTheTokenOpensIt).
                assertEquals(file, TripExport.linkFile(file, stem));
                assertNull(TripExport.linkFile(file, ""));
                assertNull(TripExport.linkFile("../" + file, stem));
                String expected = ext.equals("zip") ? "application/zip"
                        : ext.equals("csv") ? "text/csv; charset=utf-8" : "application/json; charset=utf-8";
                assertEquals(expected, TripExport.linkType(file));
            }
        }
    }

    @Test public void everyCsvDelimiterIsQuotedEvenAtTheStart() {
        for (String marker : new String[]{",", "\"", "\r", "\n"}) {
            for (String prefix : new String[]{"", "abc"}) {
                String text = prefix + marker + "fim";
                assertEquals("\"" + text.replace("\"", "\"\"") + "\"", TripExport.csvField(text));
            }
        }
        for (Number n : new Number[]{1f, 1.25f, .5, -1.5, 1e-9, 100000000000001d}) {
            assertEquals(n.doubleValue(), Double.parseDouble(TripExport.csvField(n)), 1e-12);
        }
        for (Number n : new Number[]{Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN}) {
            assertEquals("", TripExport.csvField(n));
        }
    }
}
