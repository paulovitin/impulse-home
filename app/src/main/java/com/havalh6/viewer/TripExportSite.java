package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/**
 * What the QR code's link offers: one export's three files and, for chosen trips, each trip's video
 * as one MP4 (TripMp4) with the trip's data in its trailing box, so the video alone is enough to
 * rebuild the trip on the phone. Pure Java: TripLinkTest.
 *
 * <p>The box holds gzipped JSON: {@code {format: "impulse-trip-video", version, part, parts,
 * clips: [{start, atMs, ms, tlm}], trip: <the .json export of that trip>}}. {@code start} is epoch
 * ms, {@code atMs} the clip's place in this video, {@code tlm} its telemetry log as recorded.
 */
final class TripExportSite implements TripLink.Site {
    static final int VIDEO_FORMAT_VERSION = 1;

    /** A trip with video: its clips in order, and its data when it is asked for. */
    static final class Trip {
        final long startMs;
        final List<TripMp4.Source> clips;
        final Data data;

        Trip(long startMs, List<TripMp4.Source> clips, Data data) {
            this.startMs = startMs;
            this.clips = clips;
            this.data = data;
        }
    }

    interface Data {
        String json() throws IOException;
    }

    private final File dir;
    private final String stem;
    private final List<Trip> trips;
    private List<TripLink.Item> videos;

    TripExportSite(File dir, String stem, List<Trip> trips) {
        this.dir = dir;
        this.stem = stem;
        this.trips = trips;
    }

    /** Laid out when the phone first asks: the clips may be on a slow stick. Then kept, so a resumed download matches. */
    synchronized List<TripLink.Item> videos() throws IOException {
        if (videos != null) return videos;
        List<TripLink.Item> out = new ArrayList<>();
        for (Trip t : trips) out.addAll(videosOf(t));
        return videos = Collections.unmodifiableList(out);
    }

    /** One trip's video: one file, or more when its clips were encoded differently. */
    static List<Video> videosOf(Trip t) throws IOException {
        List<Video> out = new ArrayList<>();
        List<TripMp4.Plan> plans = TripMp4.plan(t.clips, (clips, part, parts) -> trailer(t, clips, part, parts));
        for (int i = 0; i < plans.size(); i++) out.add(new Video(TripExport.videoName(t.startMs, i + 1), plans.get(i)));
        return out;
    }

    @Override
    public byte[] page() throws IOException {
        return TripExport.linkPage(stem, videos()).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public TripLink.Item item(String name) throws IOException {
        String file = TripExport.linkFile(name, stem);
        if (file != null) {
            File f = new File(dir, file);
            return f.isFile() ? new Stored(f) : null;
        }
        if (name.endsWith(".mp4")) {
            for (TripLink.Item v : videos()) if (v.name().equals(name)) return v;
        }
        return null;
    }

    private static byte[] trailer(Trip t, List<TripMp4.Clip> clips, int part, int parts) throws IOException {
        StringBuilder b = new StringBuilder("{\"format\":\"impulse-trip-video\",\"version\":").append(VIDEO_FORMAT_VERSION)
                .append(",\"part\":").append(part).append(",\"parts\":").append(parts).append(",\"clips\":[");
        for (int i = 0; i < clips.size(); i++) {
            TripMp4.Clip c = clips.get(i);
            b.append(i == 0 ? "" : ",").append("{\"start\":").append(c.source.startMs).append(",\"atMs\":").append(c.atMs)
                    .append(",\"ms\":").append(c.lengthMs).append(",\"tlm\":");
            quote(b, text(RecordingGroups.sidecar(c.source.file)));
            b.append('}');
        }
        String data = null;
        try {
            if (t.data != null) data = t.data.json();
        } catch (IOException | RuntimeException e) {
            // The video is still worth having without it.
        }
        b.append("],\"trip\":").append(data == null || data.isEmpty() ? "null" : data).append('}');
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(b.toString().getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    /** A small file's text; "" when it is not there (a clip recorded before telemetry was kept). */
    private static String text(File f) {
        if (!f.isFile() || f.length() > 16 << 20) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        try (InputStream in = new FileInputStream(f)) {
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (IOException e) {
            return "";
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }

    static final class Video implements TripLink.Item {
        private final String name;
        private final TripMp4.Plan plan;

        Video(String name, TripMp4.Plan plan) {
            this.name = name;
            this.plan = plan;
        }

        long signature() {
            return plan.signature();
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String type() {
            return "video/mp4";
        }

        @Override
        public long length() {
            return plan.length();
        }

        @Override
        public void write(OutputStream out, long from, long to) throws IOException {
            plan.write(out, from, to);
        }
    }

    private static final class Stored implements TripLink.Item {
        private final File file;
        private final long length;

        Stored(File file) {
            this.file = file;
            this.length = file.length();
        }

        @Override
        public String name() {
            return file.getName();
        }

        @Override
        public String type() {
            return TripExport.linkType(file.getName());
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public void write(OutputStream out, long from, long to) throws IOException {
            byte[] buf = new byte[64 * 1024];
            try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
                f.seek(from);
                for (long left = to - from; left > 0; ) {
                    int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new IOException("export changed");
                    out.write(buf, 0, n);
                    left -= n;
                }
            }
        }
    }
}
