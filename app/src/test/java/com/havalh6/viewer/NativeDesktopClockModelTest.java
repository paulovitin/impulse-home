package com.havalh6.viewer;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

import static com.havalh6.viewer.NativeDesktopClockModel.Surface;
import static com.havalh6.viewer.NativeDesktopClockModel.spanScale;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeDesktopClockModelTest {
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    @Test public void eachWidgetFootprintHasItsOwnCanvasAndCanonicalPanoramaSweep() {
        assertEquals(Surface.RAIL, Surface.forSlot(true, 2, 2));
        assertEquals(Surface.SMALL, Surface.forSlot(false, 1, 1));
        assertEquals(Surface.TALL, Surface.forSlot(false, 1, 2));
        assertEquals(Surface.WIDE, Surface.forSlot(false, 2, 1));
        assertEquals(Surface.SQUARE, Surface.forSlot(false, 2, 2));
        int[][] dimensions = {{224, 124, 4, 16}, {146, 124, 5, 8}, {124, 214, 4, 16},
                {296, 124, 5, 8}, {244, 208, 4, 16}};
        Surface[] surfaces = Surface.values();
        for (int i = 0; i < surfaces.length; i++) {
            Surface size = surfaces[i];
            assertArrayEquals(dimensions[i], new int[]{size.width, size.height, size.sweepInset, size.sweepRadius});
        }
        assertEquals(636.5309649, Surface.RAIL.sweepLength(), .0001);
    }

    @Test public void timeAndHandsFollowOneWallClockSnapshotAcrossMidnightAndNoon() {
        NativeDesktopClockModel model = new NativeDesktopClockModel(Locale.US, UTC);
        NativeDesktopClockModel.Snapshot midnight = model.snapshot(time(UTC, 2026, Calendar.JUNE, 1, 0, 0), "12", true);
        NativeDesktopClockModel.Snapshot noon = model.snapshot(time(UTC, 2026, Calendar.JUNE, 1, 12, 0), "system", false);
        NativeDesktopClockModel.Snapshot late = model.snapshot(time(UTC, 2026, Calendar.JUNE, 1, 23, 59), "24", false);
        assertEquals("12:00", midnight.time);
        assertEquals("AM", midnight.period);
        assertEquals("12:00", noon.time);
        assertEquals("PM", noon.period);
        assertEquals("23:59", late.time);
        assertEquals("", late.period);
        assertEquals("00:00", model.snapshot(time(UTC, 2026, Calendar.JUNE, 1, 0, 0), "system", true).time);
        assertEquals(359.5f, late.hourDegrees(), 0f);
        assertEquals(354f, late.minuteDegrees(), 0f);
        assertEquals(.5f, noon.dayProgress(), 0f);
        assertEquals(0f, midnight.hourDegrees(), 0f);
    }

    @Test public void dateAndWeekAreDeviceLocalAndSundayFirstAcrossADaylightSavingChange() {
        TimeZone local = new SimpleTimeZone(3600000, "ClockTest",
                Calendar.MARCH, -1, Calendar.SUNDAY, 2 * 3600000,
                Calendar.OCTOBER, -1, Calendar.SUNDAY, 3 * 3600000);
        long wall = time(local, 2026, Calendar.MARCH, 31, 0, 15);
        NativeDesktopClockModel.Snapshot now =
                new NativeDesktopClockModel(Locale.US, local).snapshot(wall, "24", true);
        assertEquals("00:15", now.time);
        assertEquals("TUE", now.weekdayShort);
        assertEquals("MARCH", now.monthLong);
        assertEquals("03", now.monthNumber);
        assertEquals(2, now.weekOffset);
        assertArrayEquals(new String[]{"29", "30", "31", "01", "02", "03", "04"}, now.week);
        assertTrue(now.accessible.contains("March"));
        assertEquals("22:15", new NativeDesktopClockModel(Locale.US, UTC).snapshot(wall, "24", true).time);
    }

    @Test public void tallDateSpinePreservesLocalMonthCaseWhileHeadingsStayUppercase() {
        long wall = time(UTC, 2026, Calendar.MARCH, 5, 12, 0);
        NativeDesktopClockModel.Snapshot br =
                new NativeDesktopClockModel(Locale.forLanguageTag("pt-BR"), UTC).snapshot(wall, "24", true);
        assertEquals("05 março 2026", br.spineDate);
        assertEquals("MARÇO", br.monthLong);
        NativeDesktopClockModel.Snapshot us = new NativeDesktopClockModel(Locale.US, UTC).snapshot(wall, "12", false);
        assertEquals("05 March 2026", us.spineDate);
        assertEquals("MARCH", us.monthLong);
        assertEquals("", NativeDesktopClockModel.unavailable(wall).spineDate);
    }

    @Test public void sweepAndSchedulersUseWallClockBoundariesAndRespectAnUnavailableTime() {
        assertEquals(59f / 60f, NativeDesktopClockModel.secondProgress(59_290), .00001f);
        assertEquals(0f, NativeDesktopClockModel.secondProgress(60_000), 0f);
        assertEquals(722L, NativeDesktopClockModel.nextDelay(59_290, true));
        assertEquals(60_012L, NativeDesktopClockModel.nextDelay(60_000, false));
        assertEquals(1, NativeDesktopClockModel.minuteAt(60_999));
        NativeDesktopClockModel.Snapshot invalid = NativeDesktopClockModel.unavailable(120_000);
        assertFalse(invalid.valid);
        assertEquals("—:—", invalid.time);
        assertEquals(2, invalid.minute);
    }

    @Test public void clockTimeCanFillTheReferenceSpanWhileDateLabelsOnlyShrink() {
        assertEquals(1.2f, NativeDesktopClockModel.spanScale(150, 180, true), .00001f);
        assertEquals(1f, NativeDesktopClockModel.spanScale(150, 180, false), 0f);
        assertEquals(.8f, NativeDesktopClockModel.spanScale(120, 96, true), .00001f);
        assertEquals(.8f, NativeDesktopClockModel.spanScale(120, 96, false), .00001f);
        assertEquals(1f, NativeDesktopClockModel.spanScale(0, 96, true), 0f);
    }

    @Test public void railTimeFillsTheReferenceDigitSpanWhileWidgetTimeKeepsItsNaturalWidth() {
        assertEquals(117f, 76f * spanScale(76f, 117f, Surface.RAIL.fixesTimeSpan()), .00001f);
        assertEquals(143f, 126f * spanScale(126f, 143f, Surface.RAIL.fixesTimeSpan()), .00001f);
        assertEquals(76f, 76f * spanScale(76f, 117f, Surface.WIDE.fixesTimeSpan()), 0f);
        assertEquals(106f, 126f * spanScale(126f, 106f, Surface.TALL.fixesTimeSpan()), .00001f);
    }

    private static long time(TimeZone zone, int year, int month, int day, int hour, int minute) {
        Calendar calendar = new GregorianCalendar(zone, Locale.US);
        calendar.clear();
        calendar.set(year, month, day, hour, minute);
        return calendar.getTimeInMillis();
    }
}
