package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Quando encher: APAGAR ANTIGAS" (owner, 2026-12-15): when the account refuses a trip for want of
 * room, the oldest trips we sent go, whole, until the one being sent fits. Never a starred (Salvas)
 * trip, never the one being sent, never a file that is not one of ours, and nothing at all when even
 * deleting every trip allowed would not make room. CloudCopy does the calls; this decides. Pure.
 */
final class CloudPrune {
    private CloudPrune() {}

    /** Kept free beyond the trip itself, so the next one does not refuse at once. */
    static final long MARGIN = 100L << 20;

    /** Ours (TripExport.videoName): "viagem-YYYYMMDD-HHMM", a part number, and Dropbox's " (1)" when it renamed one. */
    private static final Pattern OURS = Pattern.compile("(viagem-\\d{8}-\\d{4})(?:-\\d+)?(?: \\(\\d+\\))?\\.mp4");

    static final class Plan {
        /** The files to delete, every part of each trip. */
        final List<String> ids = new ArrayList<>();
        /** Those trips, oldest first, by {@link #key}. */
        final List<String> trips = new ArrayList<>();
        long bytes;
    }

    /** The trip a file of ours belongs to ("viagem-20261208-0753"); null when the file is not ours. */
    static String tripOf(String name) {
        Matcher m = name == null ? null : OURS.matcher(name);
        return m != null && m.matches() ? m.group(1) : null;
    }

    /** The same key for a trip in the car, by its start: the name its video was sent under. */
    static String key(long tripStartMs) {
        String n = TripExport.videoName(tripStartMs, 1);
        return n.substring(0, n.length() - ".mp4".length());
    }

    /**
     * Bytes to free so {@code tripBytes} fits with {@link #MARGIN} to spare: 0 when the account says it
     * fits already, -1 when it does not say how big it is (nothing to reason on: delete nothing).
     */
    static long need(long tripBytes, long used, long total) {
        if (total <= 0) return -1;
        return Math.max(0, tripBytes + MARGIN - (total - used));
    }

    /** The oldest whole trips, past {@code keep}, that free {@code need}; empty when they cannot. */
    static Plan plan(List<CloudStore.Item> files, Set<String> keep, long need) {
        Plan p = new Plan();
        if (need <= 0) return p;
        // Keys sort as times do.
        TreeMap<String, List<CloudStore.Item>> trips = new TreeMap<>();
        for (CloudStore.Item f : files) {
            String k = tripOf(f.name);
            if (k == null || keep.contains(k)) continue;
            List<CloudStore.Item> parts = trips.get(k);
            if (parts == null) trips.put(k, parts = new ArrayList<>());
            parts.add(f);
        }
        for (Map.Entry<String, List<CloudStore.Item>> t : trips.entrySet()) {
            if (p.bytes >= need) break;
            p.trips.add(t.getKey());
            for (CloudStore.Item f : t.getValue()) {
                p.ids.add(f.id);
                p.bytes += Math.max(0, f.size);
            }
        }
        return p.bytes >= need ? p : new Plan();
    }
}
