package com.havalh6.viewer;

import java.text.DateFormat;
import java.text.DateFormatSymbols;
import java.text.NumberFormat;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/** Clock view-box and wall-clock rules shared by the rail, widget and settings gallery. */
final class NativeDesktopClockModel {
    enum Surface {
        RAIL(224, 124, 4, 16),
        SMALL(146, 124, 5, 8),
        TALL(124, 214, 4, 16),
        WIDE(296, 124, 5, 8),
        SQUARE(244, 208, 4, 16);

        final int width;
        final int height;
        final int sweepInset;
        final int sweepRadius;

        Surface(int width, int height, int sweepInset, int sweepRadius) {
            this.width = width;
            this.height = height;
            this.sweepInset = sweepInset;
            this.sweepRadius = sweepRadius;
        }

        static Surface forSlot(boolean rail, int columns, int rows) {
            if (rail) return RAIL;
            if (columns > 1) return rows > 1 ? SQUARE : WIDE;
            return rows > 1 ? TALL : SMALL;
        }

        double sweepLength() {
            int w = width - 2 * sweepInset;
            int h = height - 2 * sweepInset;
            return 2 * (w + h - 4 * sweepRadius) + 2 * Math.PI * sweepRadius;
        }

        boolean fixesTimeSpan() {
            return this == RAIL;
        }
    }

    static final class Snapshot {
        final boolean valid;
        final long minute;
        final String hour, minutes, time, period, day, monthNumber, year;
        final String weekdayShort, weekdayLong, monthShort, monthLong, spineDate, accessible;
        final int hour24, minuteOfHour, weekOffset;
        final String[] week;

        Snapshot(long minute, String hour, String minutes, String period, String day, String monthNumber, String year,
                String weekdayShort, String weekdayLong, String monthShort, String monthLong, String spineDate, String accessible,
                int hour24, int minuteOfHour, int weekOffset, String[] week) {
            this.valid = true;
            this.minute = minute;
            this.hour = hour;
            this.minutes = minutes;
            this.time = hour + ":" + minutes;
            this.period = period;
            this.day = day;
            this.monthNumber = monthNumber;
            this.year = year;
            this.weekdayShort = weekdayShort;
            this.weekdayLong = weekdayLong;
            this.monthShort = monthShort;
            this.monthLong = monthLong;
            this.spineDate = spineDate;
            this.accessible = accessible;
            this.hour24 = hour24;
            this.minuteOfHour = minuteOfHour;
            this.weekOffset = weekOffset;
            this.week = week;
        }

        private Snapshot(long minute) {
            valid = false;
            this.minute = minute;
            hour = minutes = "—";
            time = "—:—";
            period = day = monthNumber = year = "";
            weekdayShort = weekdayLong = monthShort = monthLong = spineDate = "";
            accessible = time;
            hour24 = minuteOfHour = 0;
            weekOffset = -1;
            week = new String[]{"", "", "", "", "", "", ""};
        }

        String shortDate() {
            return valid ? weekdayShort + " " + day + " " + monthShort : "";
        }

        float hourDegrees() {
            return (hour24 % 12) * 30f + minuteOfHour * .5f;
        }

        float minuteDegrees() {
            return minuteOfHour * 6f;
        }

        float dayProgress() {
            return (hour24 * 60 + minuteOfHour) / 1440f;
        }
    }

    private final Locale locale;
    private final GregorianCalendar calendar;
    private final GregorianCalendar weekCursor;
    private final DateFormat longDate;
    private final NumberFormat digits;
    private final NumberFormat number;
    private final String[] shortWeekdays;
    private final String[] longWeekdays;
    private final String[] shortMonths;
    private final String[] longMonths;
    private final String[] months;
    private final String[] periods;

    NativeDesktopClockModel(Locale locale, TimeZone zone) {
        this.locale = locale;
        calendar = new GregorianCalendar(zone, locale);
        weekCursor = new GregorianCalendar(zone, locale);
        longDate = DateFormat.getDateInstance(DateFormat.FULL, locale);
        longDate.setCalendar(new GregorianCalendar(zone, locale));
        digits = NumberFormat.getIntegerInstance(locale);
        digits.setGroupingUsed(false);
        digits.setMinimumIntegerDigits(2);
        number = NumberFormat.getIntegerInstance(locale);
        number.setGroupingUsed(false);
        DateFormatSymbols symbols = DateFormatSymbols.getInstance(locale);
        shortWeekdays = upper(symbols.getShortWeekdays());
        longWeekdays = upper(symbols.getWeekdays());
        shortMonths = upper(symbols.getShortMonths());
        months = symbols.getMonths();
        longMonths = upper(months.clone());
        periods = symbols.getAmPmStrings();
    }

    private String[] upper(String[] names) {
        for (int i = 0; i < names.length; i++) names[i] = names[i].toUpperCase(locale);
        return names;
    }

    Snapshot snapshot(long wallTime, String format, boolean system24) {
        try {
            calendar.setTimeInMillis(wallTime);
            int h = calendar.get(Calendar.HOUR_OF_DAY);
            int m = calendar.get(Calendar.MINUTE);
            int d = calendar.get(Calendar.DAY_OF_MONTH);
            int w = calendar.get(Calendar.DAY_OF_WEEK);
            int month = calendar.get(Calendar.MONTH);
            int year = calendar.get(Calendar.YEAR);
            boolean military = "24".equals(format) || (!"12".equals(format) && system24);
            String hour = digits.format(military ? h : (h + 11) % 12 + 1);
            String minute = digits.format(m);
            String period = military ? "" : periods[h / 12];
            weekCursor.setTimeInMillis(wallTime);
            int weekOffset = w - Calendar.SUNDAY;
            weekCursor.add(Calendar.DATE, -weekOffset);
            String[] week = new String[7];
            for (int i = 0; i < week.length; i++) {
                week[i] = digits.format(weekCursor.get(Calendar.DAY_OF_MONTH));
                weekCursor.add(Calendar.DATE, 1);
            }
            String audible = hour + ":" + minute + (period.isEmpty() ? "" : " " + period)
                    + ", " + longDate.format(calendar.getTime());
            String day = digits.format(d);
            String yearText = number.format(year);
            return new Snapshot(minuteAt(wallTime), hour, minute, period, day, digits.format(month + 1),
                    yearText, shortWeekdays[w], longWeekdays[w], shortMonths[month], longMonths[month],
                    day + " " + months[month] + " " + yearText, audible, h, m, weekOffset, week);
        } catch (RuntimeException ignored) {
            return unavailable(wallTime);
        }
    }

    static Snapshot unavailable(long wallTime) {
        return new Snapshot(minuteAt(wallTime));
    }

    static long minuteAt(long wallTime) {
        return wallTime / 60_000L - (wallTime % 60_000L < 0 ? 1 : 0);
    }

    static float secondProgress(long wallTime) {
        return elapsed(wallTime, 60_000L) / 1000L / 60f;
    }

    static long nextDelay(long wallTime, boolean seconds) {
        long step = seconds ? 1000L : 60_000L;
        return step - elapsed(wallTime, step) + 12L;
    }

    static float spanScale(float measured, float span, boolean fixed) {
        if (!(measured > 0) || !(span > 0)) return 1f;
        return fixed ? span / measured : Math.min(1f, span / measured);
    }

    private static long elapsed(long wallTime, long step) {
        long remainder = wallTime % step;
        return remainder < 0 ? remainder + step : remainder;
    }
}
