package com.havalh6.viewer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The joined video against a small reader of its own: every sample must come back, in order, with its time. */
public class TripMp4Test {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    // ── A clip as MediaMuxer writes it: ftyp, free, mdat, moov last ────────

    static byte[] box(String type, byte[]... parts) {
        int n = 8;
        for (byte[] p : parts) n += p.length;
        ByteBuffer b = ByteBuffer.allocate(n).putInt(n).put(type.getBytes(StandardCharsets.US_ASCII));
        for (byte[] p : parts) b.put(p);
        return b.array();
    }

    static byte[] ints(int... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (int i : v) b.putInt(i);
        return b.array();
    }

    /** {@code samples} with the given sizes and 100-tick times, the first and every third a keyframe, two to a chunk. */
    static byte[] clip(String codec, int mark, int... sizes) {
        ByteArrayOutputStream media = new ByteArrayOutputStream();
        byte[] ftyp = box("ftyp", "mp42".getBytes(StandardCharsets.US_ASCII), ints(0));
        byte[] free = box("free", new byte[24]);
        int start = ftyp.length + free.length + 8;
        int[] chunks = new int[(sizes.length + 1) / 2];
        ByteBuffer stss = ByteBuffer.allocate(400);
        int keys = 0;
        for (int i = 0; i < sizes.length; i++) {
            if (i % 2 == 0) chunks[i / 2] = start + media.size();
            byte[] s = new byte[sizes[i]];
            Arrays.fill(s, (byte) (mark + i));
            media.write(s, 0, s.length);
            if (i % 3 == 0) {
                stss.putInt(i + 1);
                keys++;
            }
        }
        boolean odd = sizes.length % 2 == 1 && sizes.length > 1;
        byte[] stsc = sizes.length == 1 ? ints(0, 1, 1, 1, 1)
                : odd ? ints(0, 2, 1, 2, 1, chunks.length, 1, 1) : ints(0, 1, 1, 2, 1);
        byte[] stbl = box("stbl", box("stsd", ints(0, 1), codec.getBytes(StandardCharsets.US_ASCII)),
                box("stts", ints(0, 2, sizes.length - 1, 100, 1, 50)),
                box("stss", ints(0, keys), Arrays.copyOf(stss.array(), keys * 4)),
                box("stsz", ints(0, 0, sizes.length), ints(sizes)), box("stsc", stsc),
                box("stco", ints(0, chunks.length), ints(chunks)));
        byte[] hdlr = box("hdlr", ints(0, 0), "vide".getBytes(StandardCharsets.US_ASCII), new byte[13]);
        byte[] mdia = box("mdia", box("mdhd", ints(0, 1, 1, 1000, 999, 0)), hdlr,
                box("minf", box("vmhd", ints(1, 0, 0)), box("dinf", new byte[4]), stbl));
        byte[] tkhd = box("tkhd", ints(7, 1, 1, 1, 0, 999, 0, 0, 0, 0, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000),
                ints(1760 << 16, 720 << 16));
        byte[] moov = box("moov", box("mvhd", new byte[100]), box("trak", tkhd, mdia));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] b : new byte[][] {ftyp, free, box("mdat", media.toByteArray()), moov}) out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private TripMp4.Source source(String name, long start, byte[] clip) throws IOException {
        File f = tmp.newFile(name);
        Files.write(f.toPath(), clip);
        return new TripMp4.Source(f, start);
    }

    // ── A reader ───────────────────────────────────────────────────────────

    static int[] find(byte[] b, int from, int to, String path) {
        String want = path.contains("/") ? path.substring(0, path.indexOf('/')) : path;
        ByteBuffer v = ByteBuffer.wrap(b);
        for (int at = from; at + 8 <= to; at += v.getInt(at)) {
            if (!new String(b, at + 4, 4, StandardCharsets.US_ASCII).equals(want)) continue;
            int end = at + v.getInt(at);
            return want.equals(path) ? new int[] {at + 8, end} : find(b, at + 8, end, path.substring(want.length() + 1));
        }
        return null;
    }

    private static final String STBL = "moov/trak/mdia/minf/stbl/";

    /** Each sample's bytes, walked through stsc + stco + stsz as a player does. */
    static List<byte[]> samples(byte[] f) {
        ByteBuffer v = ByteBuffer.wrap(f);
        int z = find(f, 0, f.length, STBL + "stsz")[0], c = find(f, 0, f.length, STBL + "stsc")[0],
                o = find(f, 0, f.length, STBL + "stco")[0];
        List<byte[]> out = new ArrayList<>();
        int runs = v.getInt(c + 4), chunks = v.getInt(o + 4), n = 0;
        for (int i = 1, r = 0; i <= chunks; i++) {
            while (r + 1 < runs && v.getInt(c + 8 + (r + 1) * 12) <= i) r++;
            int at = v.getInt(o + 8 + (i - 1) * 4);
            for (int k = 0; k < v.getInt(c + 12 + r * 12); k++, n++) {
                int size = v.getInt(z + 12 + n * 4);
                out.add(Arrays.copyOfRange(f, at, at + size));
                at += size;
            }
        }
        assertEquals(v.getInt(z + 8), n);
        return out;
    }

    static byte[] all(TripMp4.Plan p) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        p.write(o, 0, p.length());
        assertEquals(p.length(), o.size());
        return o.toByteArray();
    }

    @Test
    public void everySampleComesBackInOrder() throws IOException {
        byte[] a = clip("hvc1", 10, 30, 7, 9, 4, 12), b = clip("hvc1", 60, 5, 6), c = clip("hvc1", 90, 8, 3, 1);
        List<TripMp4.Plan> plans = TripMp4.plan(Arrays.asList(source("a", 1000, a), source("b", 2000, b), source("c", 3000, c)), null);
        assertEquals(1, plans.size());
        byte[] f = all(plans.get(0));
        List<byte[]> want = new ArrayList<>(samples(a));
        want.addAll(samples(b));
        want.addAll(samples(c));
        List<byte[]> got = samples(f);
        assertEquals(want.size(), got.size());
        for (int i = 0; i < want.size(); i++) assertArrayEquals("sample " + i, want.get(i), got.get(i));
        // Keyframes: 1 and 4 of the first, 1 of the second (6), 1 of the third (8).
        int s = find(f, 0, f.length, STBL + "stss")[0];
        ByteBuffer v = ByteBuffer.wrap(f);
        assertEquals(4, v.getInt(s + 4));
        assertEquals(1, v.getInt(s + 8));
        assertEquals(4, v.getInt(s + 12));
        assertEquals(6, v.getInt(s + 16));
        assertEquals(8, v.getInt(s + 20));
    }

    @Test
    public void clipsFollowEachOtherInTime() throws IOException {
        TripMp4.Plan p = TripMp4.plan(Arrays.asList(source("a", 5000, clip("hvc1", 1, 4, 4, 4)),
                source("b", 99000, clip("hvc1", 9, 4, 4))), null).get(0);
        assertEquals(0, p.clips.get(0).atMs);
        assertEquals(250, p.clips.get(0).lengthMs);
        assertEquals(250, p.clips.get(1).atMs);
        assertEquals(150, p.clips.get(1).lengthMs);
        assertEquals(5000, p.startMs());
        byte[] f = all(p);
        // mvhd version 1: the duration in ms.
        assertEquals(400, ByteBuffer.wrap(f).getLong(find(f, 0, f.length, "moov/mvhd")[0] + 24));
    }

    @Test
    public void anyRangeIsThatPartOfTheFile() throws IOException {
        TripMp4.Plan p = TripMp4.plan(Arrays.asList(source("a", 1, clip("hvc1", 1, 40, 41, 42)),
                source("b", 2, clip("hvc1", 9, 43, 44))), (c, n, m) -> new byte[] {1, 2, 3}).get(0);
        byte[] f = all(p);
        for (int from = 0; from <= f.length; from += 7) {
            for (int to = from; to <= f.length; to += 31) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                p.write(o, from, to);
                assertArrayEquals(Arrays.copyOfRange(f, from, to), o.toByteArray());
            }
        }
    }

    @Test
    public void theIndexComesFirstAndTheTripLast() throws IOException {
        TripMp4.Plan p = TripMp4.plan(Arrays.asList(source("a", 1, clip("hvc1", 1, 4, 4))),
                (c, n, m) -> ("part " + n + "/" + m).getBytes(StandardCharsets.US_ASCII)).get(0);
        byte[] f = all(p);
        int moov = find(f, 0, f.length, "moov")[0], mdat = find(f, 0, f.length, "mdat")[0];
        int[] uuid = find(f, 0, f.length, "uuid");
        assertTrue(moov < mdat && mdat < uuid[0]);
        assertEquals(f.length, uuid[1]);
        assertArrayEquals(TripMp4.TRIP_UUID, Arrays.copyOfRange(f, uuid[0], uuid[0] + 16));
        assertEquals("part 1/1", new String(f, uuid[0] + 16, uuid[1] - uuid[0] - 16, StandardCharsets.US_ASCII));
    }

    @Test
    public void anotherEncodingStartsAnotherFile() throws IOException {
        List<TripMp4.Plan> p = TripMp4.plan(Arrays.asList(source("a", 1, clip("hvc1", 1, 4, 4)), source("b", 2, clip("hvc1", 5, 4, 4)),
                source("c", 3, clip("avc1", 9, 4, 4))), null);
        assertEquals(2, p.size());
        assertEquals(2, p.get(0).clips.size());
        assertEquals(1, p.get(1).clips.size());
    }

    @Test
    public void aBrokenClipIsLeftOut() throws IOException {
        byte[] good = clip("hvc1", 1, 4, 4);
        byte[] wild = good.clone();
        int stco = find(wild, 0, wild.length, STBL + "stco")[0];
        ByteBuffer.wrap(wild).putInt(stco + 8, 0x7fffffff);
        List<TripMp4.Plan> p = TripMp4.plan(Arrays.asList(source("cut", 1, Arrays.copyOf(good, good.length - 40)),
                source("empty", 2, new byte[0]), source("wild", 3, wild), source("ok", 4, good),
                new TripMp4.Source(new File(tmp.getRoot(), "gone"), 5)), null);
        assertEquals(1, p.size());
        assertEquals(1, p.get(0).clips.size());
        assertEquals(4, p.get(0).startMs());
        assertTrue(TripMp4.plan(new ArrayList<>(), null).isEmpty());
    }

    @Test
    public void aClipThatChangedStopsTheDownload() throws IOException {
        TripMp4.Source a = source("a", 1, clip("hvc1", 1, 4, 4));
        TripMp4.Plan p = TripMp4.plan(Arrays.asList(a), null).get(0);
        Files.write(a.file.toPath(), new byte[10]);
        try {
            p.write(new ByteArrayOutputStream(), 0, p.length());
            fail();
        } catch (IOException expected) {
        }
    }
}
