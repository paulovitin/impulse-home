package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TelemetryEncoderTest {
    private static final String SPD = "car.basic.vehicle_speed";
    private static final String GEAR = "car.basic.gear_status";

    private static String[] lines(StringBuilder b) {
        return b.toString().split("\n");
    }

    @Test
    public void headerThenSnapshotOfWhatWasHeardBefore() {
        TelemetryEncoder e = new TelemetryEncoder();
        e.offer(SPD, "12.5", 0);
        e.offer(GEAR, "3", 0);
        StringBuilder b = new StringBuilder();
        e.open(1000, 1_700_000_000_000L, "cam-20261203-130000.mp4", b);
        String[] l = lines(b);
        assertEquals("H6TLM 1 1700000000000 cam-20261203-130000.mp4", l[0]);
        // Sorted by key: gear before speed. Each id declared once, at first use.
        assertEquals("#k gear car.basic.gear_status", l[1]);
        assertEquals("0 gear 3", l[2]);
        assertEquals("#k spd car.basic.vehicle_speed", l[3]);
        assertEquals("0 spd 12.5", l[4]);
    }

    @Test
    public void withinTheBandIsNotWritten() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        assertTrue(e.offer(SPD, "50.0", 0));
        assertFalse(e.offer(SPD, "50.4", 500));
        assertTrue(e.offer(SPD, "50.5", 1000));
        String[] l = lines(b);
        assertEquals("0 spd 50.0", l[2]);
        assertEquals("1000 spd 50.5", l[3]);
        assertEquals(4, l.length);
    }

    @Test
    public void dtIsSinceThePreviousRecordOfAnyKey() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        e.offer(SPD, "10", 200);
        e.offer(GEAR, "4", 450);
        String[] l = lines(b);
        assertEquals("200 spd 10", l[2]);
        assertEquals("250 gear 4", l[4]);
    }

    @Test
    public void aChangeHeldByTheIntervalIsWrittenLater() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        e.offer(SPD, "10", 0);
        assertFalse(e.offer(SPD, "20", 40)); // inside the 100 ms interval
        assertEquals(0, e.flushDue(80));
        assertEquals(1, e.flushDue(100));
        String[] l = lines(b);
        assertEquals("100 spd 20", l[l.length - 1]);
        assertEquals(0, e.flushDue(500));
    }

    @Test
    public void aHeldChangeThatReturnsIsDropped() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        e.offer(SPD, "10", 0);
        e.offer(SPD, "20", 40);
        e.offer(SPD, "10.2", 60); // back within the band of what is written
        assertEquals(0, e.flushDue(200));
    }

    @Test
    public void unknownKeysAreIgnoredAndLampsByPrefix() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        assertFalse(e.offer("app.media.title", "x", 0));
        assertNull(TelemetryEncoder.specOf("car.hvac.fan_speed"));
        assertTrue(e.offer("car.ipk_light.abs_indicator", "1", 0));
        assertTrue(b.toString().contains("#k L.abs_indicator car.ipk_light.abs_indicator\n0 L.abs_indicator 1\n"));
    }

    @Test
    public void theBlindSpotIsKeptPerSide() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        assertTrue(e.offer("car.ipk_info.bsd_lca_warning_reqleft", "1", 0));
        assertTrue(e.offer("car.ipk_info.bsd_lca_warning_reqright", "2", 0));
        assertTrue(b.toString().contains("0 bsdL 1\n"));
        assertTrue(b.toString().contains("0 bsdR 2\n"));
    }

    @Test
    public void textAndVectorsCompareExactlyAndStayOneLine() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        assertTrue(e.offer("car.basic.door_status", "{0,0,0,0,0}", 0));
        assertFalse(e.offer("car.basic.door_status", "{0,0,0,0,0}", 500));
        assertTrue(e.offer("car.basic.door_status", "{1,0,0,0,0}", 600));
        assertTrue(e.offer("app.navigation.directions", "{\"a\":1,\n\"b\":2}", 700));
        assertTrue(b.toString().endsWith("100 nav {\"a\":1, \"b\":2}\n"));
    }

    @Test
    public void nothingIsWrittenWhileClosedButTheSnapshotKeepsIt() {
        TelemetryEncoder e = new TelemetryEncoder();
        StringBuilder b = new StringBuilder();
        e.open(0, 0, "c", b);
        e.close();
        assertFalse(e.offer(SPD, "33", 10));
        StringBuilder b2 = new StringBuilder();
        e.open(20, 0, "d", b2);
        assertTrue(b2.toString().contains("0 spd 33\n"));
    }

    @Test
    public void idsAreUnique() {
        assertTrue(TelemetryEncoder.idsUnique());
    }
}
