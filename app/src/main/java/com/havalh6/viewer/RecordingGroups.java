package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.List;

/**
 * Clips -> recordings. CameraRecorder cuts a file every minute so a crash costs a minute at most;
 * the driver sees one entry per stretch recorded without a break. Pure, so it runs in a JVM test.
 */
final class RecordingGroups {
    /** A pause up to this long is the same recording (a segment cut, a frame-rate switch). */
    static final long MAX_GAP_MS = 15_000L;
    /** No clip is longer than this; a copied file's modification time says nothing about its end. */
    static final long MAX_CLIP_MS = 120_000L;

    private RecordingGroups() {}

    static final class Clip {
        final String name;
        final long start;
        final long end;
        final long bytes;
        final boolean kept;
        /** Where it is on disk; recordings can be in the car's memory or on a USB stick. */
        java.io.File file;

        Clip(String name, long start, long end, long bytes, boolean kept) {
            this.name = name;
            this.start = start;
            this.end = Math.max(start, Math.min(end, start + MAX_CLIP_MS));
            this.bytes = bytes;
            this.kept = kept;
        }
    }

    static final class Group {
        final List<Clip> clips = new ArrayList<>();

        /** The first clip's name. */
        String id() {
            return clips.get(0).name;
        }

        long start() {
            return clips.get(0).start;
        }

        long end() {
            return clips.get(clips.size() - 1).end;
        }

        long bytes() {
            long n = 0;
            for (Clip c : clips) n += c.bytes;
            return n;
        }

        /** Starred only when every clip of it is safe from pruning. */
        boolean kept() {
            for (Clip c : clips) if (!c.kept) return false;
            return true;
        }
    }

    /** Oldest first, clips in order inside each. */
    static List<Group> of(List<Clip> clips) {
        List<Clip> in = new ArrayList<>(clips);
        in.sort((a, b) -> Long.compare(a.start, b.start));
        List<Group> out = new ArrayList<>();
        Group g = null;
        for (Clip c : in) {
            if (g == null || c.start - g.end() > MAX_GAP_MS) {
                g = new Group();
                out.add(g);
            }
            g.clips.add(c);
        }
        return out;
    }

    /** A clip's telemetry log: {@code cam-X.mp4} -> {@code cam-X.tlm}, same folder. */
    static java.io.File sidecar(java.io.File clip) {
        String n = clip.getName();
        return new java.io.File(clip.getParentFile(), (n.endsWith(".mp4") ? n.substring(0, n.length() - 4) : n) + ".tlm");
    }

    static Group find(List<Group> groups, String id) {
        for (Group g : groups) if (g.id().equals(id)) return g;
        return null;
    }
}
