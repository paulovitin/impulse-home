package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The trip manager's list (Viagens): ENERGIA's trips and the camera's recordings in one list,
 * newest first, each row with the icons of what it has. A recording that belongs to no listed trip
 * gets a row of its own. Pure, so it runs in a JVM test. The cloud's marks come with wave 5.
 */
final class TripManagerRows {
    /** A row's icons, in the order they are drawn. */
    enum Mark { REC, PARK, VIDEO, EXPIRED, USE, LOCAL, USB, KEPT }

    /** What the video box shows when it has no picture: an icon and a word. */
    enum Picture { CAMERA, CAMERA_OFF, USB, REC, PARK }

    /** The trip now: recording, parked, or neither. */
    enum Now { NONE, REC, PARK }

    static final class Recording {
        final String id;
        final long start, end, bytes, trip;
        final boolean kept, usb, live;

        Recording(String id, long start, long end, long bytes, long trip, boolean kept, boolean usb, boolean live) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.bytes = bytes;
            this.trip = trip;
            this.kept = kept;
            this.usb = usb;
            this.live = live;
        }
    }

    static final class Row {
        /** The trip's start; 0 for the trip being recorded and for a recording of its own. */
        final long start;
        final boolean live;
        final JSONObject trip;
        /** This row's recordings: the trip's, or the one recording a row of its own shows. */
        final List<Recording> recordings;
        /** Set when the row is a recording without a listed trip. */
        final Recording recording;
        final List<Mark> marks;

        Row(long start, boolean live, JSONObject trip, List<Recording> recordings, Recording recording, List<Mark> marks) {
            this.start = start;
            this.live = live;
            this.trip = trip;
            this.recordings = recordings;
            this.recording = recording;
            this.marks = marks;
        }

        /** The list's selection: "live", the trip's start, or "rec:" and the recording. */
        String key() {
            return live ? "live" : recording != null ? "rec:" + recording.id : Long.toString(start);
        }

        long at() {
            return live ? Long.MAX_VALUE : recording != null ? recording.start : trip.optLong("startMs");
        }
    }

    /** The video box of the selected row. */
    static final class Box {
        /** There is a video to open: the box shows the video's length, not an icon. */
        final boolean open;
        final Picture picture;
        final String text;

        Box(boolean open, Picture picture, String text) {
            this.open = open;
            this.picture = picture;
            this.text = text;
        }
    }

    private TripManagerRows() {}

    /** CameraRecorder.listJson's "recordings". */
    static List<Recording> recordings(JSONArray list) {
        List<Recording> out = new ArrayList<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null || o.optString("id", "").isEmpty()) continue;
            out.add(new Recording(o.optString("id"), o.optLong("start"), o.optLong("end"), o.optLong("bytes"),
                    o.isNull("trip") ? 0 : o.optLong("trip"), o.optBoolean("kept"), o.optBoolean("usb"), o.optBoolean("live")));
        }
        return out;
    }

    /** TripRecorder.videoJson: each trip with video, true while it is there, false once it expired. */
    static Map<Long, Boolean> video(JSONArray list) {
        Map<Long, Boolean> out = new HashMap<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o != null && o.has("trip")) out.put(o.optLong("trip"), !o.has("deleted"));
        }
        return out;
    }

    static List<Recording> of(List<Recording> all, long trip) {
        List<Recording> out = new ArrayList<>();
        if (trip == 0) return out;
        for (Recording c : all) if (c.trip == trip) out.add(c);
        return out;
    }

    /**
     * The list: the trip being recorded, the first {@code count} saved trips, and a row for each
     * recording that belongs to none of them. Newest first. {@code keptOnly} (Salvas) keeps the rows
     * whose video is starred; the trip being recorded is never one of them.
     */
    static List<Row> rows(JSONObject live, JSONArray trips, int count, List<Recording> recordings,
                          Map<Long, Boolean> video, Now now, boolean keptOnly) {
        List<Row> rows = new ArrayList<>();
        Set<Long> listed = new HashSet<>();
        if (live != null) rows.add(new Row(0, true, live, new ArrayList<>(), null, nowMarks(now)));
        int n = trips == null ? 0 : Math.min(count, trips.length());
        for (int i = 0; i < n; i++) {
            JSONObject t = trips.optJSONObject(i);
            if (t == null) continue;
            long start = t.optLong("startMs");
            listed.add(start);
            List<Recording> mine = of(recordings, start);
            rows.add(new Row(start, false, t, mine, null, marks(start, mine, video)));
        }
        for (Recording c : recordings) {
            if (c.live && live != null) continue; // the trip being recorded says it is recording
            if (c.trip != 0 && listed.contains(c.trip)) continue;
            List<Recording> one = Collections.singletonList(c);
            rows.add(new Row(0, false, null, one, c, c.live ? nowMarks(now) : marks(0, one, video)));
        }
        Collections.sort(rows, (x, y) -> Long.compare(y.at(), x.at()));
        if (!keptOnly) return rows;
        List<Row> kept = new ArrayList<>();
        for (Row r : rows) {
            if (r.live) continue;
            for (Recording c : r.recordings) if (c.kept) { kept.add(r); break; }
        }
        return kept;
    }

    /** What a trip ({@code start}, 0 for none) has: video or expired video, figures, where it is stored, starred. */
    static List<Mark> marks(long start, List<Recording> recordings, Map<Long, Boolean> video) {
        List<Mark> out = new ArrayList<>();
        if (!recordings.isEmpty()) out.add(Mark.VIDEO);
        else if (start != 0 && Boolean.FALSE.equals(video.get(start))) out.add(Mark.EXPIRED);
        if (start != 0) out.add(Mark.USE);
        boolean local = false, usb = false, kept = !recordings.isEmpty();
        for (Recording c : recordings) {
            if (c.usb) usb = true; else local = true;
            kept &= c.kept;
        }
        if (local) out.add(Mark.LOCAL);
        if (usb) out.add(Mark.USB);
        if (kept) out.add(Mark.KEPT);
        return out;
    }

    static List<Mark> nowMarks(Now now) {
        List<Mark> out = new ArrayList<>();
        if (now == Now.REC) out.add(Mark.REC);
        else if (now == Now.PARK) out.add(Mark.PARK);
        return out;
    }

    /** The trip being recorded: recording while the camera records, parked in P. */
    static Now now(String recorderState, boolean parked) {
        if ("recording".equals(recorderState) || "starting".equals(recorderState)) return Now.REC;
        return parked ? Now.PARK : Now.NONE;
    }

    /** The video box: the video to open, or why there is none. {@code usbIn}: the USB stick is there. */
    static Box box(Row row, Map<Long, Boolean> video, Now now, boolean usbIn) {
        boolean live = row.live;
        for (Recording c : row.recordings) live |= c.live;
        Now shown = live ? now : Now.NONE;
        boolean has = !row.recordings.isEmpty();
        if (has && !live) return new Box(true, Picture.CAMERA, "");
        long start = row.recording == null && !row.live ? row.start : 0;
        Boolean mark = start == 0 ? null : video.get(start);
        boolean gone = !has && Boolean.FALSE.equals(mark);
        boolean away = !has && Boolean.TRUE.equals(mark) && !usbIn;
        Picture picture = shown == Now.REC ? Picture.REC : shown == Now.PARK ? Picture.PARK
                : has || live ? Picture.CAMERA : away ? Picture.USB : Picture.CAMERA_OFF;
        String text = live ? (shown == Now.REC ? "Gravando" : shown == Now.PARK ? "Estacionado" : "Em viagem")
                : gone ? "Expirado" : away ? "Sem USB" : "Sem vídeo";
        return new Box(false, picture, text);
    }

    /** Debug builds: the demo trips' recordings, as 1.0.3 lists them. Star and delete stay in memory. */
    static final class Demo {
        final Set<Long> kept = new HashSet<>();
        final Map<Long, Long> gone = new HashMap<>();

        /**
         * One recording of one-minute clips over each third trip, the fifth's expired a week after it
         * ended, as in the car most trips have figures and no video. Fills {@code video} as videoJson would.
         */
        List<Recording> recordings(JSONArray trips, Map<Long, Boolean> video) {
            List<Recording> out = new ArrayList<>();
            int n = trips == null ? 0 : trips.length();
            for (int i = 0; i < n; i++) {
                if (i % 3 != 0 && i != 4) continue;
                JSONObject t = trips.optJSONObject(i);
                if (t == null) continue;
                long start = t.optLong("startMs"), end = t.optLong("endMs");
                long minutes = Math.max(1, (end - start + 59_999) / 60_000);
                if (i == 4 && !gone.containsKey(start)) gone.put(start, end + 7 * 86_400_000L);
                video.put(start, !gone.containsKey(start));
                if (gone.containsKey(start)) continue;
                out.add(new Recording(DemoVideo.PREFIX + start + "-" + end, start, start + minutes * 60_000,
                        minutes * 5 * 1_048_576, start, kept.contains(start), false, false));
            }
            Collections.sort(out, (x, y) -> Long.compare(y.start, x.start));
            return out;
        }
    }

    /** "Hoje 18:10", "Ontem 08:13", "Seg 14 · 18:22". */
    static String when(long ms, long now) {
        Calendar d = Calendar.getInstance(), today = Calendar.getInstance();
        d.setTimeInMillis(ms);
        today.setTimeInMillis(now);
        String hm = String.format(Locale.ROOT, "%02d:%02d", d.get(Calendar.HOUR_OF_DAY), d.get(Calendar.MINUTE));
        long days = Math.round((midnight(today) - midnight(d)) / 86_400_000.0);
        if (days == 0) return "Hoje " + hm;
        if (days == 1) return "Ontem " + hm;
        String[] names = {"Dom", "Seg", "Ter", "Qua", "Qui", "Sex", "Sáb"};
        return names[d.get(Calendar.DAY_OF_WEEK) - 1] + " " + d.get(Calendar.DAY_OF_MONTH) + " · " + hm;
    }

    private static long midnight(Calendar c) {
        Calendar day = (Calendar) c.clone();
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        return day.getTimeInMillis();
    }

    /** "45 s", "12 min", "1 h 05". */
    static String length(long ms) {
        long s = Math.max(0, Math.round(ms / 1000.0));
        if (s < 60) return s + " s";
        long m = Math.round(s / 60.0);
        return m < 60 ? m + " min" : m / 60 + " h " + String.format(Locale.ROOT, "%02d", m % 60);
    }

    /** "320 MB", "1,4 GB". */
    static String size(long bytes) {
        double gb = 1024.0 * 1024 * 1024;
        if (bytes >= gb) return String.format(Locale.ROOT, "%.1f", bytes / gb).replace('.', ',') + " GB";
        return Math.max(0, Math.round(bytes / (1024.0 * 1024))) + " MB";
    }

    /** A recording's own row: does it belong to a trip older than the list? */
    static String kind(Recording c) {
        return c.trip == 0 ? "Sem viagem · " : "Viagem · ";
    }
}
