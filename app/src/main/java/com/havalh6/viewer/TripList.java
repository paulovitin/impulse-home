package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Viagens drawer's list (docs/features/trips-and-recordings.md, step 9): which trips a period
 * shows and how a row reads. Pure, so it runs in a JVM test.
 */
final class TripList {
    /** Rolling periods, not calendar ones: on a Monday "Semana" must not be empty. */
    static final int WEEK = 0;
    static final int MONTH = 1;
    static final int ALL = 2;
    private static final long DAY_MS = 86_400_000L;
    private static final String[] DAYS = {"dom", "seg", "ter", "qua", "qui", "sex", "sáb"};

    static final int NO_VIDEO = 0;
    static final int VIDEO = 1;
    /** Had video, all of it pruned since. */
    static final int EXPIRED = 2;

    private TripList() {}

    static final class Item {
        final long start;
        final long end;
        final double km;
        final String from;
        final String to;
        final int video;

        Item(long start, long end, double km, String from, String to, int video) {
            this.start = start;
            this.end = Math.max(start, end);
            this.km = km;
            this.from = from == null ? "" : from;
            this.to = to == null ? "" : to;
            this.video = video;
        }
    }

    /** {@code all} (newest first) of the period ending at {@code now}, in the same order. */
    static List<Item> inPeriod(List<Item> all, int period, long now) {
        if (period == ALL) return new ArrayList<>(all);
        long from = now - (period == MONTH ? 30 : 7) * DAY_MS;
        List<Item> out = new ArrayList<>();
        for (Item i : all) if (i.start >= from) out.add(i);
        return out;
    }

    /** {@code period}, or the narrowest wider one that shows the trip being played. */
    static int showing(List<Item> all, int period, long now, long current) {
        boolean known = false;
        for (Item i : all) known |= i.start == current;
        if (!known) return period;
        for (int p = period; p < ALL; p++) if (indexOf(inPeriod(all, p, now), current) >= 0) return p;
        return ALL;
    }

    static int indexOf(List<Item> items, long start) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).start == start) return i;
        return -1;
    }

    /** "Centro → Voldac", one place when it is the same, "Parado" for parked time, "Viagem" unknown. */
    static String title(Item i) {
        if (new TripMedia.Trip(i.start, i.end, i.km).parked()) return "Parado";
        if (i.from.isEmpty() && i.to.isEmpty()) return "Viagem";
        if (i.from.equals(i.to)) return i.from;
        return (i.from.isEmpty() ? "—" : i.from) + " → " + (i.to.isEmpty() ? "—" : i.to);
    }

    /** "qua 09/12 · 18:29 · 12 km · 1h39". */
    static String meta(Item i, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone, Locale.US);
        c.setTimeInMillis(i.start);
        long min = Math.round((i.end - i.start) / 60_000.0);
        String km = i.km >= 10 ? String.valueOf(Math.round(i.km)) : String.format(Locale.US, "%.1f", i.km).replace('.', ',');
        return String.format(Locale.US, "%s %02d/%02d · %02d:%02d · %s km · %s",
                DAYS[c.get(Calendar.DAY_OF_WEEK) - 1], c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1,
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), km,
                min >= 60 ? String.format(Locale.US, "%dh%02d", min / 60, min % 60) : min + " min");
    }
}
