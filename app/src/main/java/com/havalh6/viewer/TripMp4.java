package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One MP4 out of a trip's one-minute clips, without re-encoding and without a temporary file: the
 * head unit has no room for a second copy. {@link #plan} reads only the clips' indexes and lays the
 * new file out ({@code ftyp, moov, mdat, uuid}); {@link #write} then produces any byte range of it,
 * so a phone can resume a download. The index comes first: a phone plays it while it downloads.
 *
 * <p>The clips (CameraRecorder, MediaMuxer) hold one video track each and start on a keyframe, so
 * joining is putting their sample tables end to end. Only clips encoded alike can share a track; a
 * change of quality or codec during the trip starts another file. Pure Java: TripMp4Test.
 */
final class TripMp4 {
    /** Marks our trailing box; players skip a {@code uuid} box they do not know. */
    static final byte[] TRIP_UUID = {
            0x49, 0x6d, 0x70, 0x54, 0x72, 0x69, 0x70, 0x56, (byte) 0x9c, 0x41, 0x7e, 0x02, (byte) 0xb5, 0x33, 0x0d, 0x68};
    /** Seconds between 1904 (MP4) and 1970 (Unix). */
    private static final long MP4_EPOCH_S = 2_082_844_800L;
    private static final long MAX_MOOV = 64L << 20;

    private TripMp4() {}

    static final class Source {
        final File file;
        final long startMs;

        Source(File file, long startMs) {
            this.file = file;
            this.startMs = startMs;
        }
    }

    /** A clip's place in the joined video. */
    static final class Clip {
        final Source source;
        final long atMs;
        final long lengthMs;

        Clip(Source source, long atMs, long lengthMs) {
            this.source = source;
            this.atMs = atMs;
            this.lengthMs = lengthMs;
        }
    }

    /** What goes in the trailing box, once the clips' places are known. */
    interface Trailer {
        byte[] bytes(List<Clip> clips, int part, int parts) throws IOException;
    }

    static final class Plan {
        final List<Clip> clips = new ArrayList<>();
        private byte[] head;
        private byte[] tail;
        private final List<Track> tracks = new ArrayList<>();
        private long media;

        long length() {
            return head.length + media + tail.length;
        }

        long startMs() {
            return clips.get(0).source.startMs;
        }

        /** Same signature, same bytes: an upload begun before a restart may go on. */
        long signature() {
            java.util.zip.CRC32 c = new java.util.zip.CRC32();
            c.update(head);
            c.update(tail);
            return c.getValue() << 24 ^ length();
        }

        /** Bytes [from, to) of the file. A clip that is gone or changed since {@link #plan} ends it with an error. */
        void write(OutputStream out, long from, long to) throws IOException {
            if (from < 0 || to > length() || from > to) throw new IllegalArgumentException("range");
            long at = piece(out, head, 0, from, to);
            byte[] buf = null;
            for (Track t : tracks) {
                long a = Math.max(from, at), b = Math.min(to, at + t.mediaLength);
                if (a < b) {
                    if (buf == null) buf = new byte[128 * 1024];
                    try (RandomAccessFile f = new RandomAccessFile(t.source.file, "r")) {
                        if (f.length() != t.fileLength) throw new IOException("clip changed: " + t.source.file.getName());
                        f.seek(t.mediaStart + (a - at));
                        for (long left = b - a; left > 0; ) {
                            int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) throw new EOFException(t.source.file.getName());
                            out.write(buf, 0, n);
                            left -= n;
                        }
                    }
                }
                at += t.mediaLength;
            }
            piece(out, tail, at, from, to);
        }

        private static long piece(OutputStream out, byte[] b, long at, long from, long to) throws IOException {
            long a = Math.max(from, at), e = Math.min(to, at + b.length);
            if (a < e) out.write(b, (int) (a - at), (int) (e - a));
            return at + b.length;
        }
    }

    /** One clip's index. */
    private static final class Track {
        Source source;
        long fileLength;
        long mediaStart;
        long mediaLength;
        int timescale;
        long duration;
        byte[] tkhd;
        byte[] hdlr;
        byte[] vmhd;
        byte[] dinf;
        byte[] stsd;
        byte[] stts;
        byte[] ctts;
        byte[] stss;
        byte[] stsc;
        int samples;
        int[] sizes;
        long[] chunks;

        /** Same codec settings, size, rotation and clock: these can be one track. */
        boolean alike(Track o) {
            return timescale == o.timescale && Arrays.equals(stsd, o.stsd)
                    && Arrays.equals(Arrays.copyOfRange(tkhd, tkhd.length - 44, tkhd.length),
                            Arrays.copyOfRange(o.tkhd, o.tkhd.length - 44, o.tkhd.length));
        }
    }

    /**
     * The trip's video as one file, or several when the encoding changed on the way. Clips that
     * cannot be read (cut short by a power loss, gone) are left out. Empty: nothing playable.
     */
    static List<Plan> plan(List<Source> sources, Trailer trailer) throws IOException {
        List<List<Track>> runs = new ArrayList<>();
        List<Track> run = null;
        for (Source s : sources) {
            Track t;
            try {
                t = read(s);
            } catch (IOException | RuntimeException e) {
                continue;
            }
            if (run == null || !run.get(0).alike(t)) {
                run = new ArrayList<>();
                runs.add(run);
            }
            run.add(t);
        }
        List<Plan> out = new ArrayList<>();
        for (int i = 0; i < runs.size(); i++) out.add(join(runs.get(i), trailer, i + 1, runs.size()));
        return out;
    }

    // ── Reading a clip's index ─────────────────────────────────────────────

    private static Track read(Source s) throws IOException {
        Track t = new Track();
        t.source = s;
        ByteBuffer moov = null;
        try (RandomAccessFile f = new RandomAccessFile(s.file, "r")) {
            t.fileLength = f.length();
            for (long at = 0; at + 8 <= t.fileLength; ) {
                f.seek(at);
                long size = f.readInt() & 0xffffffffL;
                int type = f.readInt();
                int header = 8;
                if (size == 1) {
                    size = f.readLong();
                    header = 16;
                } else if (size == 0) {
                    size = t.fileLength - at;
                }
                if (size < header || size > t.fileLength - at) throw new IOException("box");
                if (type == MDAT) {
                    if (t.mediaLength > 0) throw new IOException("two mdat");
                    t.mediaStart = at + header;
                    t.mediaLength = size - header;
                } else if (type == MOOV) {
                    if (size > MAX_MOOV) throw new IOException("moov size");
                    byte[] b = new byte[(int) size - header];
                    f.readFully(b);
                    moov = ByteBuffer.wrap(b);
                }
                at += size;
            }
        }
        if (moov == null || t.mediaLength <= 0) throw new IOException("no index");
        ByteBuffer trak = null;
        for (ByteBuffer b : children(moov, TRAK)) {
            byte[] h = bytes(child(child(b, MDIA), HDLR));
            if (h.length >= 12 && ByteBuffer.wrap(h).getInt(8) == VIDE) {
                trak = b;
                t.hdlr = h;
                break;
            }
        }
        if (trak == null) throw new IOException("no video");
        t.tkhd = bytes(child(trak, TKHD));
        ByteBuffer mdia = child(trak, MDIA);
        ByteBuffer mdhd = child(mdia, MDHD);
        t.timescale = mdhd.getInt(mdhd.get(0) == 1 ? 20 : 12);
        ByteBuffer minf = child(mdia, MINF);
        t.vmhd = bytes(child(minf, VMHD));
        t.dinf = bytes(child(minf, DINF));
        ByteBuffer stbl = child(minf, STBL);
        t.stsd = bytes(child(stbl, STSD));
        t.stts = bytes(child(stbl, STTS));
        t.stsc = bytes(child(stbl, STSC));
        t.ctts = optional(stbl, CTTS);
        t.stss = optional(stbl, STSS);
        ByteBuffer z = child(stbl, STSZ);
        int same = z.getInt(4);
        t.samples = z.getInt(8);
        if (t.samples <= 0 || t.timescale <= 0 || t.samples > (same == 0 ? (z.limit() - 12) / 4 : 1 << 24)) {
            throw new IOException("samples");
        }
        t.sizes = new int[t.samples];
        long bytes = 0;
        for (int i = 0; i < t.samples; i++) {
            t.sizes[i] = same != 0 ? same : z.getInt(12 + i * 4);
            bytes += t.sizes[i] & 0xffffffffL;
        }
        if (bytes > t.mediaLength) throw new IOException("sizes");
        ByteBuffer co = find(stbl, STCO);
        boolean wide = co == null;
        if (wide) co = child(stbl, CO64);
        t.chunks = new long[count(co, wide ? 8 : 4)];
        for (int i = 0; i < t.chunks.length; i++) {
            long at = wide ? co.getLong(8 + i * 8) : co.getInt(8 + i * 4) & 0xffffffffL;
            if (at < t.mediaStart || at >= t.mediaStart + t.mediaLength) throw new IOException("chunk");
            t.chunks[i] = at - t.mediaStart;
        }
        ByteBuffer tt = ByteBuffer.wrap(t.stts);
        long n = 0;
        for (int i = 0, c = count(tt, 8); i < c; i++) {
            n += tt.getInt(8 + i * 8);
            t.duration += (tt.getInt(8 + i * 8) & 0xffffffffL) * (tt.getInt(12 + i * 8) & 0xffffffffL);
        }
        if (n != t.samples || t.duration <= 0) throw new IOException("times");
        count(ByteBuffer.wrap(t.stsc), 12);
        if (t.stss != null) count(ByteBuffer.wrap(t.stss), 4);
        if (t.ctts != null) count(ByteBuffer.wrap(t.ctts), 8);
        return t;
    }

    /** A table's entry count, checked against its size. */
    private static int count(ByteBuffer table, int entry) throws IOException {
        int n = table.getInt(4);
        if (n < 0 || 8 + (long) n * entry > table.limit()) throw new IOException("table");
        return n;
    }

    private static List<ByteBuffer> children(ByteBuffer in, int type) throws IOException {
        List<ByteBuffer> out = new ArrayList<>();
        for (int at = 0; at + 8 <= in.limit(); ) {
            int size = in.getInt(at);
            if (size < 8 || size > in.limit() - at) throw new IOException("box");
            if (in.getInt(at + 4) == type) {
                ByteBuffer d = in.duplicate();
                d.limit(at + size);
                d.position(at + 8);
                out.add(d.slice());
            }
            at += size;
        }
        return out;
    }

    private static ByteBuffer find(ByteBuffer in, int type) throws IOException {
        List<ByteBuffer> l = children(in, type);
        return l.isEmpty() ? null : l.get(0);
    }

    private static ByteBuffer child(ByteBuffer in, int type) throws IOException {
        ByteBuffer b = find(in, type);
        if (b == null) throw new IOException("box missing");
        return b;
    }

    private static byte[] optional(ByteBuffer in, int type) throws IOException {
        ByteBuffer b = find(in, type);
        return b == null ? null : bytes(b);
    }

    private static byte[] bytes(ByteBuffer b) {
        byte[] out = new byte[b.limit()];
        b.duplicate().get(out);
        return out;
    }

    // ── Writing the joined one ─────────────────────────────────────────────

    private static Plan join(List<Track> tracks, Trailer trailer, int part, int parts) throws IOException {
        Plan p = new Plan();
        p.tracks.addAll(tracks);
        int scale = tracks.get(0).timescale;
        long ticks = 0;
        for (Track t : tracks) {
            long at = ticks * 1000 / scale;
            ticks += t.duration;
            p.clips.add(new Clip(t.source, at, ticks * 1000 / scale - at));
            p.media += t.mediaLength;
        }
        byte[] extra = trailer == null ? new byte[0] : trailer.bytes(p.clips, part, parts);
        p.tail = extra.length == 0 ? extra : box("uuid", TRIP_UUID, extra);

        byte[] ftyp = box("ftyp", "mp42".getBytes(StandardCharsets.US_ASCII), ints(0),
                "isommp42".getBytes(StandardCharsets.US_ASCII));
        boolean bigMdat = p.media + 8 > 0xffffffffL;
        byte[] mdat = bigMdat
                ? cat(ints(1, MDAT), longs(p.media + 16))
                : ints((int) (p.media + 8), MDAT);
        // 64-bit chunk places only when needed; the index's own size does not depend on their values.
        boolean wide = p.media + MAX_MOOV > 0xffffffffL;
        int moov = moov(tracks, ticks, scale, 0, wide).length;
        long media = ftyp.length + (long) moov + mdat.length;
        p.head = cat(ftyp, moov(tracks, ticks, scale, media, wide), mdat);
        return p;
    }

    private static byte[] moov(List<Track> tracks, long ticks, int scale, long media, boolean wide) throws IOException {
        Track first = tracks.get(0);
        long made = first.source.startMs / 1000 + MP4_EPOCH_S;
        long ms = ticks * 1000 / scale;
        int samples = 0, chunks = 0, stts = 0, stss = 0, stsc = 0, ctts = 0;
        boolean sync = false, offsets = false;
        for (Track t : tracks) {
            sync |= t.stss != null;
            offsets |= t.ctts != null;
        }
        ByteArrayOutputStream bt = new ByteArrayOutputStream(), bs = new ByteArrayOutputStream(),
                bc = new ByteArrayOutputStream(), bz = new ByteArrayOutputStream(),
                bo = new ByteArrayOutputStream(), bq = new ByteArrayOutputStream();
        DataOutputStream ot = new DataOutputStream(bt), os = new DataOutputStream(bs), oc = new DataOutputStream(bc),
                oz = new DataOutputStream(bz), oo = new DataOutputStream(bo), oq = new DataOutputStream(bq);
        long at = media;
        for (Track t : tracks) {
            ByteBuffer b = ByteBuffer.wrap(t.stts);
            int n = b.getInt(4);
            ot.write(t.stts, 8, n * 8);
            stts += n;
            if (sync) {
                // A clip with no table is all keyframes.
                b = t.stss == null ? null : ByteBuffer.wrap(t.stss);
                n = b == null ? t.samples : b.getInt(4);
                for (int i = 0; i < n; i++) os.writeInt(samples + (b == null ? i + 1 : b.getInt(8 + i * 4)));
                stss += n;
            }
            if (offsets) {
                if (t.ctts == null) {
                    oq.writeInt(t.samples);
                    oq.writeInt(0);
                    ctts++;
                } else {
                    n = ByteBuffer.wrap(t.ctts).getInt(4);
                    oq.write(t.ctts, 8, n * 8);
                    ctts += n;
                }
            }
            b = ByteBuffer.wrap(t.stsc);
            n = b.getInt(4);
            for (int i = 0; i < n; i++) {
                oc.writeInt(chunks + b.getInt(8 + i * 12));
                oc.writeInt(b.getInt(12 + i * 12));
                oc.writeInt(b.getInt(16 + i * 12));
            }
            stsc += n;
            for (int size : t.sizes) oz.writeInt(size);
            for (long c : t.chunks) {
                if (wide) oo.writeLong(at + c);
                else oo.writeInt((int) (at + c));
            }
            samples += t.samples;
            chunks += t.chunks.length;
            at += t.mediaLength;
        }
        byte[] stbl = box("stbl", box("stsd", first.stsd),
                box("stts", ints(0, stts), bt.toByteArray()),
                sync ? box("stss", ints(0, stss), bs.toByteArray()) : new byte[0],
                offsets ? box("ctts", new byte[] {first.ctts == null ? 0 : first.ctts[0], 0, 0, 0}, ints(ctts), bq.toByteArray())
                        : new byte[0],
                box("stsz", ints(0, 0, samples), bz.toByteArray()),
                box("stsc", ints(0, stsc), bc.toByteArray()),
                box(wide ? "co64" : "stco", ints(0, chunks), bo.toByteArray()));
        // Version 1 headers: 64-bit times. The last 60 bytes of tkhd (layer … matrix, size) are the clip's own.
        byte[] v1 = {1, 0, 0, 0};
        byte[] mdhd = box("mdhd", v1, longs(made, made), ints(scale), longs(ticks), ints(0x55c40000));
        byte[] mdia = box("mdia", mdhd, box("hdlr", first.hdlr),
                box("minf", box("vmhd", first.vmhd), box("dinf", first.dinf), stbl));
        byte[] tkhd = box("tkhd", new byte[] {1, 0, 0, 7}, longs(made, made), ints(1, 0), longs(ms),
                Arrays.copyOfRange(first.tkhd, first.tkhd.length - 60, first.tkhd.length));
        byte[] mvhd = box("mvhd", v1, longs(made, made), ints(1000), longs(ms), ints(0x00010000, 0x01000000, 0, 0),
                ints(0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000), new byte[24], ints(2));
        return box("moov", mvhd, box("trak", tkhd, mdia));
    }

    private static byte[] box(String type, byte[]... parts) {
        long n = 8;
        for (byte[] p : parts) n += p.length;
        ByteBuffer b = ByteBuffer.allocate((int) n);
        b.putInt((int) n).put(type.getBytes(StandardCharsets.US_ASCII));
        for (byte[] p : parts) b.put(p);
        return b.array();
    }

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] ints(int... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (int i : v) b.putInt(i);
        return b.array();
    }

    private static byte[] longs(long... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 8);
        for (long i : v) b.putLong(i);
        return b.array();
    }

    private static int fourcc(String s) {
        return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3);
    }

    private static final int MOOV = fourcc("moov"), MDAT = fourcc("mdat"), TRAK = fourcc("trak"), TKHD = fourcc("tkhd"),
            MDIA = fourcc("mdia"), MDHD = fourcc("mdhd"), HDLR = fourcc("hdlr"), VIDE = fourcc("vide"),
            MINF = fourcc("minf"), VMHD = fourcc("vmhd"), DINF = fourcc("dinf"), STBL = fourcc("stbl"),
            STSD = fourcc("stsd"), STTS = fourcc("stts"), CTTS = fourcc("ctts"), STSS = fourcc("stss"),
            STSC = fourcc("stsc"), STSZ = fourcc("stsz"), STCO = fourcc("stco"), CO64 = fourcc("co64");
}
