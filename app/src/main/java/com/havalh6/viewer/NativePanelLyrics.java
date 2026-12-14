package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared lyrics state and the five rows around the current playback position. */
final class NativePanelLyrics {
    enum Status { LOADING, READY, NONE, OFFLINE }

    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.,:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);
    private static final int[] BACKOFF = {4000, 10000, 20000};
    private String track = "";
    private Status status = Status.NONE;
    private boolean interrupted;
    private List<Line> lines = Collections.emptyList();
    private int retries, shown = Integer.MIN_VALUE;
    private String[] visible;

    boolean select(String nextTrack) {
        // A brief gap in playback metadata hides the five rows without discarding
        // the selected song or a response still on its way.
        boolean gap = nextTrack.isEmpty();
        if (gap != interrupted) {
            interrupted = gap;
            shown = Integer.MIN_VALUE;
        }
        if (gap || nextTrack.equals(track)) return false;
        track = nextTrack;
        retries = 0;
        lines = Collections.emptyList();
        boolean lookup = track.charAt(0) != '\u0001';
        set(lookup ? Status.LOADING : Status.NONE);
        return lookup;
    }

    boolean result(String answer, String lrc, boolean definitive) {
        if (track.isEmpty() || track.charAt(0) == '\u0001' || !answer.equals(track)) return false;
        lines = parse(lrc);
        set(lines.isEmpty() ? definitive ? Status.NONE : Status.OFFLINE : Status.READY);
        return true;
    }

    boolean result(String currentTrack, String answer, String lrc, boolean definitive) {
        // While closed, the selected lyrics can still belong to the previous song.
        // Finish its pending request, but only signal a repaint for the playing song.
        boolean current = currentTrack.equals(answer);
        if (!current && status != Status.LOADING) return false;
        return result(answer, lrc, definitive) && current;
    }

    boolean retry(String currentTrack, boolean auto) {
        return select(currentTrack) || retry(auto);
    }

    boolean retry(boolean auto) {
        if (!offline() || (auto && retries >= BACKOFF.length)) return false;
        retries = auto ? retries + 1 : 0;
        set(Status.LOADING);
        return true;
    }

    int retryDelay() { return offline() && retries < BACKOFF.length ? BACKOFF[retries] : 0; }
    private Status visibleStatus() { return interrupted ? Status.NONE : status; }
    boolean offline() { return visibleStatus() == Status.OFFLINE; }
    boolean message() { return visibleStatus() != Status.READY; }

    private void set(Status next) {
        status = next;
        shown = Integer.MIN_VALUE;
    }

    String[] at(long position) {
        Status display = visibleStatus();
        int index = display == Status.READY ? indexAt(position) : -2;
        if (index == shown && visible != null) return visible;
        shown = index;
        visible = new String[]{"", "", "", "", ""};
        if (display == Status.READY) {
            for (int row = 0; row < visible.length; row++) {
                int j = index + row - 2;
                if (j < 0 || j >= lines.size()) continue;
                String line = lines.get(j).text;
                visible[row] = line.isEmpty() ? "♪" : line;
            }
        } else {
            visible[2] = display == Status.LOADING ? "Buscando letra…"
                    : display == Status.OFFLINE ? "Letras indisponíveis · toque para tentar de novo"
                    : "Sem letras sincronizadas para esta faixa";
        }
        return visible;
    }

    private int indexAt(long position) {
        int lo = 0, hi = lines.size() - 1, current = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).time <= position) { current = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        return current;
    }

    private static List<Line> parse(String lrc) {
        List<Line> result = new ArrayList<>();
        Matcher offsetTag = OFFSET.matcher(lrc);
        long offset = offsetTag.find() ? Math.round(NativePanelData.number(offsetTag.group(1))) : 0;
        for (String raw : lrc.split("\\r?\\n")) {
            Matcher stamps = STAMP.matcher(raw);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (stamps.find()) {
                long mm = Long.parseLong(stamps.group(1)), ss = Long.parseLong(stamps.group(2));
                String fraction = stamps.group(3);
                long ms = fraction == null ? 0 : Long.parseLong((fraction + "00").substring(0, 3));
                times.add((mm * 60 + ss) * 1000 + ms - offset);
                end = stamps.end();
            }
            if (!times.isEmpty()) {
                String text = raw.substring(end).trim();
                for (long stamp : times) result.add(new Line(stamp, text));
            }
        }
        Collections.sort(result, (a, b) -> Long.compare(a.time, b.time));
        return result;
    }

    private static final class Line {
        final long time;
        final String text;
        Line(long time, String text) { this.time = time; this.text = text; }
    }
}
